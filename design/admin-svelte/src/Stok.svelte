<script>
  import { untrack } from 'svelte'
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import Status from './Status.svelte'
  import { get } from './api.js'
  import { rp, pct, qty, unit, qtyUnit, when, stockStatus, suggestBuy, KIND } from './fmt.js'
  let { version, now, id = '', q: query = {} } = $props()

  const tone = { habis: 'danger', menipis: 'warning', aman: 'success' }
  let status = $state(['habis', 'menipis', 'aman', 'beli'].includes(query.f) ? query.f : '')
  let category = $state('')
  let search = $state('')
  let sort = $state({ key: 'status', dir: 1 })
  let data = $state(null)
  let error = $state('')
  async function load() {
    try { data = await get('stok'); error = '' } catch (e) { if (!data) error = e.message }
  }
  $effect(() => { void version; untrack(load) })

  const items = $derived((data?.items ?? []).map((p) => {
    const st = stockStatus(p), buy = suggestBuy(p)
    return { ...p, status: st, buy, buyCost: (buy * p.average_cost) / 100, value: (Math.max(0, p.stock) * p.average_cost) / 100, margin: p.price ? ((p.price - p.average_cost) / p.price) * 100 : 0 }
  }))
  const order = { habis: 0, menipis: 1, aman: 2 }
  const rows = $derived.by(() => {
    const n = search.trim().toLowerCase()
    const list = items.filter((p) => (!category || p.category === category) && (!status || (status === 'beli' ? p.buy > 0 : p.status === status))
      && (!n || p.name.toLowerCase().includes(n) || p.barcode === n))
    const v = { status: (p) => order[p.status] * 1e9 + (p.minimum ? p.available / p.minimum : p.available), name: (p) => p.name, value: (p) => p.value, margin: (p) => p.margin }[sort.key]
    return list.toSorted((a, b) => { const x = v(a), y = v(b); return (typeof x === 'string' ? x.localeCompare(y, 'id') : x - y) * sort.dir })
  })
  const count = (s) => items.filter((p) => (s === 'beli' ? p.buy > 0 : p.status === s)).length
  const toBuy = $derived(items.filter((p) => p.buy > 0))
  const buyTotal = $derived(toBuy.reduce((a, p) => a + p.buyCost, 0))
  // Dikelompokkan menurut pemasok terakhir; yang pemasoknya tidak tercatat di akhir.
  const NO_SUPPLIER = 'Pemasok belum tercatat'
  const bySupplier = $derived(Object.entries(Object.groupBy(toBuy, (p) => p.supplier || NO_SUPPLIER))
    .sort(([a], [b]) => (a === NO_SUPPLIER) - (b === NO_SUPPLIER) || a.localeCompare(b, 'id')))
  const stockValue = $derived(items.reduce((a, p) => a + p.value, 0))
  const by = (key) => (sort = { key, dir: sort.key === key ? -sort.dir : key === 'value' || key === 'margin' ? -1 : 1 })
  const fill = (p) => Math.min(100, (Math.max(0, p.available) / Math.max(1, p.minimum * 2)) * 100)
  const pc = (n) => n.toLocaleString('id-ID', { minimumFractionDigits: 1, maximumFractionDigits: 1 }) + '%'

  let copied = $state('')
  async function copy() {
    const text = `Daftar belanja ${new Date(now).toLocaleDateString('id-ID')}\n` + bySupplier.map(([s, l]) => `\n${s}\n` + l.map((p) => `- ${p.name}: ${qtyUnit(p.buy, p.unit)}`).join('\n')).join('\n')
    try { await navigator.clipboard.writeText(text); copied = 'Tersalin' } catch { copied = 'Tidak bisa menyalin' }
    setTimeout(() => (copied = ''), 2500)
  }

  // Detail barang
  let selId = $state(id || null)
  let detail = $state(null)
  let detailError = $state('')
  $effect(() => {
    const want = selId; void version
    if (!want) { detail = null; return }
    untrack(() => get(`stok/${encodeURIComponent(want)}`).then((d) => { if (selId === want) { detail = d; detailError = '' } }, (e) => (detailError = e.message)))
  })
  const sel = $derived(items.find((p) => p.id === selId))
  const open = (p) => { selId = p.id; detail = null; history.replaceState(null, '', `#stok/${encodeURIComponent(p.id)}`) }
  const close = () => { selId = null; history.replaceState(null, '', '#stok') }
</script>

{#snippet sortBtn(key, label)}
  <button onclick={() => by(key)} aria-label="Urutkan menurut {label}">{label}{#if sort.key === key}<Icon name={sort.dir < 0 ? 'down' : 'up'} size={16} />{/if}</button>
{/snippet}

<div class="chips" role="group" aria-label="Status stok">
  {#each [['', 'Semua', items.length], ['habis', 'Habis', count('habis')], ['menipis', 'Menipis', count('menipis')], ['aman', 'Aman', count('aman')], ['beli', 'Perlu dibeli', count('beli')]] as [k, l, n]}
    <button class="chip" aria-pressed={status === k} onclick={() => (status = k)}>{#if status === k}<Icon name="check" size={18} />{/if}{l}{' '}<span class="n">{n}</span></button>
  {/each}
</div>

<div class="toolbar">
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari nama barang atau barcode" bind:value={search} /></label>
  <label class="field sel"><select bind:value={category} aria-label="Kategori"><option value="">Semua kategori</option>{#each data?.categories ?? [] as c}<option>{c}</option>{/each}</select></label>
  {#if data}<span class="muted t-body-s total">Nilai stok {rp(stockValue)} (harga modal)</span>{/if}
</div>

{#if !data}
  <Status {error} onretry={load} />
{:else}
{#if (status === 'beli' || status === 'habis' || status === 'menipis') && toBuy.length}
  <section class="card buy" aria-label="Daftar belanja">
    <span class="ic"><Icon name="cart" size={20} /></span>
    <div><b>Perkiraan belanja {rp(buyTotal)}</b><small>{toBuy.length} barang dari {bySupplier.length} pemasok, cukup untuk 14 hari menurut penjualan 30 hari terakhir (paling sedikit dua kali stok minimum), dengan harga modal rata-rata</small></div>
    <button class="btn tonal" onclick={copy}><Icon name={copied === 'Tersalin' ? 'check' : 'copy'} />{copied || 'Salin daftar belanja'}</button>
  </section>
{/if}

<section class="card dl stok-dl" aria-label="Daftar stok">
  <div class="dl-head"><span>{@render sortBtn('name', 'Barang')}</span><span>{@render sortBtn('status', 'Tersedia')}</span><span class="r c-opt">Ditahan servis</span><span class="r">Harga jual</span><span class="r c-opt">{@render sortBtn('margin', 'Margin')}</span><span class="r">{#if status === 'beli'}Saran beli{:else}{@render sortBtn('value', 'Nilai stok')}{/if}</span></div>
  {#each rows as p (p.id)}
    <button class="dl-row" aria-current={selId === p.id} onclick={() => open(p)}>
      <span class="m-main"><span class="strong">{p.name}</span><small>{#if status === 'beli'}{p.supplier || NO_SUPPLIER} · terjual {qtyUnit(p.sold30, p.unit)} dalam 30 hari{:else}{p.category || 'Tanpa kategori'}{p.reserved ? ` · ${qtyUnit(p.reserved, p.unit)} ditahan servis` : ''}{/if}</small></span>
      <span class="m-num avail">
        <span class="line"><b class="tone-{tone[p.status]}">{p.status === 'habis' ? 'Habis' : qtyUnit(p.available, p.unit)}</b><small class="hide-m">{p.minimum ? `min ${qty(p.minimum)}` : 'tanpa minimum'}</small></span>
        <span class="meter hide-m"><i class={tone[p.status]} style="width:{fill(p)}%"></i></span>
      </span>
      <span class="r muted c-opt">{p.reserved ? qtyUnit(p.reserved, p.unit) : '—'}</span>
      <span class="r m-num2">{rp(p.price)}</span>
      <span class="r c-opt">{pc(p.margin)}</span>
      <span class="r">{status === 'beli' ? qtyUnit(p.buy, p.unit) : rp(p.value)}</span>
      <span class="m-sub m-only">{status === 'beli' ? `${p.supplier || NO_SUPPLIER} · beli ${qtyUnit(p.buy, p.unit)} · ` : ''}{p.category || 'Tanpa kategori'}{p.minimum ? ` · min ${qtyUnit(p.minimum, p.unit)}` : ''}{p.reserved ? ` · ditahan ${qty(p.reserved)}` : ''}</span>
    </button>
  {:else}
    <div class="dl-empty">
      {#if items.length}<b>Tidak ada barang yang cocok</b>Ganti status, kategori, atau kata pencarian.
      {:else}<b>Belum ada data barang</b>Daftar barang muncul setelah HP kasir mengirim data.{/if}
    </div>
  {/each}
</section>
<p class="muted t-body-s hint">Tersedia = stok fisik dikurangi suku cadang yang ditahan untuk servis yang belum diambil. Batang penuh berarti dua kali stok minimum.</p>
{/if}

{#if selId && (sel || detail || detailError)}
  {@const p = detail?.item ? { ...detail.item, ...(sel ?? {}) } : sel}
  <Sheet title={p?.name ?? 'Barang'} subtitle={p ? `${p.category || 'Tanpa kategori'}${p.barcode ? ' · ' + p.barcode : ''}` : ''} onclose={close}>
    {#if !p}<p class="muted">{detailError}</p>
    {:else}
      {@const st = stockStatus(p)}
      <dl class="facts">
        <div><dt>Tersedia</dt><dd class="tone-{tone[st]}">{qtyUnit(p.available, p.unit)}</dd></div>
        <div><dt>Stok minimum</dt><dd>{p.minimum ? qtyUnit(p.minimum, p.unit) : '—'}</dd></div>
        <div><dt>Stok fisik</dt><dd>{qtyUnit(p.stock, p.unit)}</dd></div>
        <div><dt>Ditahan servis</dt><dd>{qtyUnit(p.reserved, p.unit)}</dd></div>
        <div><dt>Harga jual</dt><dd>{rp(p.price)}</dd></div>
        <div><dt>Modal rata-rata</dt><dd>{rp(p.average_cost)}</dd></div>
        <div><dt>Terjual 30 hari</dt><dd>{qtyUnit(p.sold30, p.unit)}</dd></div>
        <div><dt>Pemasok terakhir</dt><dd>{p.supplier || '—'}</dd></div>
        <div><dt>Margin</dt><dd>{p.price ? pct(p.price - p.average_cost, p.price) : '—'}</dd></div>
        <div><dt>Nilai stok</dt><dd>{rp((Math.max(0, p.stock) * p.average_cost) / 100)}</dd></div>
      </dl>
      {#if suggestBuy(p)}<p class="buy-note"><Icon name="cart" size={20} />Saran beli {qtyUnit(suggestBuy(p), p.unit)}, sekitar {rp((suggestBuy(p) * p.average_cost) / 100)}</p>{/if}
      <h3 class="section-title">Mutasi terakhir</h3>
      {#if !detail}<p class="muted t-body-s">Memuat…</p>
      {:else}
        <ol class="tl">
          {#each detail.movements as x}
            <li class={x.kind}><span class="dot"></span><span class="tx"><span class="strong">{KIND[x.kind] ?? x.kind}</span><small>{when(x.created_at, now)}{x.operator ? ` · ${x.operator}` : ''}</small></span>
              <span class="q"><b class:plus={x.delta > 0}>{x.delta > 0 ? '+' : ''}{qty(x.delta)}</b><small>sisa {qty(x.balance)}</small></span></li>
          {:else}<li class="none muted">Belum ada mutasi.</li>{/each}
        </ol>
        {#if detail.receipts.length}
          <h3 class="section-title">Barang masuk</h3>
          <ul class="rc">
            {#each detail.receipts.slice(0, 5) as r}
              <li><span class="tx"><span class="strong" class:void={r.reversal}>{qtyUnit(r.quantity, p.unit)}{r.supplier ? ` dari ${r.supplier}` : ''}</span><small>{when(r.created_at, now)}{r.operator ? ` · ${r.operator}` : ''}{r.reversal ? ` · dibatalkan: ${r.reversal}` : ''}</small></span><b>{rp(r.amount_paid)}</b></li>
            {/each}
          </ul>
        {/if}
      {/if}
    {/if}
  </Sheet>
{/if}

<style>
  .chips { margin-bottom: var(--s3) }
  .stok-dl { --cols: minmax(0, 1.6fr) minmax(150px, 1fr) 104px 112px 80px 120px }
  @media (max-width: 1199px) { .stok-dl { --cols: minmax(0, 1.4fr) minmax(130px, 1fr) 104px 112px } .stok-dl :global(.c-opt) { display: none } }
  .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: var(--s3); margin-bottom: var(--s4) }
  .search { flex: 1 1 260px; max-width: 420px } .sel { width: 220px } .total { margin-left: auto }
  .buy { display: flex; align-items: center; gap: var(--s4); padding: var(--s3) var(--s4) var(--s3) var(--s5); margin-bottom: var(--s4); background: var(--warning-c); border-color: transparent; color: var(--on-warning-c) }
  .buy div { flex: 1; display: flex; flex-direction: column } .buy b { font-weight: 600 } .buy small { opacity: .85 }
  .buy .ic { width: 36px; height: 36px; border-radius: var(--r-s); background: var(--surface); display: grid; place-items: center; color: var(--warning); flex: none }
  .avail .line { display: flex; justify-content: space-between; align-items: baseline; gap: var(--s2); margin-bottom: 6px }
  .avail b { font-weight: 600 } .avail small { margin: 0 }
  .strong { font-weight: 500 }
  .void { text-decoration: line-through }
  .hint { margin-top: var(--s2) }
  .buy-note { display: flex; align-items: center; gap: var(--s2); margin-top: var(--s3); padding: var(--s3); border-radius: var(--r-m); background: var(--warning-c); color: var(--on-warning-c); font-size: 14px }
  .tl { position: relative }
  .tl::before { content: ''; position: absolute; left: 5px; top: 14px; bottom: 14px; width: 2px; background: var(--outline-variant) }
  .tl li { display: grid; grid-template-columns: 12px minmax(0, 1fr) auto; gap: var(--s3); padding: 10px 0; position: relative }
  .tl li.none { display: block; padding-left: var(--s5) }
  .tl .dot { width: 12px; height: 12px; border-radius: 50%; background: var(--surface); border: 2px solid var(--outline); margin-top: 4px }
  .tl .MASUK .dot { background: var(--success); border-color: var(--success) } .tl .SERVIS .dot { border-color: var(--info) } .tl .KOREKSI .dot, .tl .OPNAME .dot { border-color: var(--warning) }
  .tx { display: flex; flex-direction: column; min-width: 0 } .tx small, .q small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .q { text-align: right; display: flex; flex-direction: column } .q b { font-weight: 600 } .q b.plus { color: var(--success) }
  .rc li { display: flex; justify-content: space-between; gap: var(--s3); align-items: center; padding: 10px 0; border-bottom: 1px solid var(--outline-variant) }
  .rc b { font-weight: 600 }
  @media (max-width: 599px) {
    .toolbar { gap: var(--s2) } .search { flex-basis: 100%; max-width: none } .sel { flex: 1; width: auto } .total { display: none }
    .buy { flex-wrap: wrap; padding: var(--s3) var(--s4) } .buy .btn { width: 100% }
    .hide-m { display: none } .avail .line { margin: 0 }
  }
</style>
