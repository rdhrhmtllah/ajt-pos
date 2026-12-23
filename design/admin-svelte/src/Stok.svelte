<script>
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import { catalog, movements, dayLabel, rp } from './data.js'
  let { id = '', q: query = {} } = $props()

  const kindLabel = { MASUK: 'Barang masuk', PENJUALAN: 'Penjualan', SERVIS: 'Dipakai servis', KOREKSI: 'Koreksi', OPNAME: 'Stok opname' }
  const items = catalog.map((p) => {
    const free = p.avail - p.reserved
    const status = free <= 0 ? 'habis' : free <= p.min ? 'menipis' : 'aman'
    const buy = status === 'aman' ? 0 : p.min * 2 - Math.max(0, free)
    return { ...p, free, status, buy, buyCost: buy * p.cost, value: Math.max(0, p.avail) * p.cost, margin: ((p.price - p.cost) / p.price) * 100 }
  })
  const cats = [...new Set(items.map((p) => p.category))]
  const tone = { habis: 'danger', menipis: 'warning', aman: 'success' }
  let status = $state(['habis', 'menipis', 'aman', 'beli'].includes(query.f) ? query.f : '')
  let category = $state('')
  let search = $state('')
  let sort = $state({ key: 'status', dir: 1 })
  let selName = $state(id || null)
  const sel = $derived(items.find((p) => p.name === selName))
  let copied = $state('')

  const order = { habis: 0, menipis: 1, aman: 2 }
  const rows = $derived.by(() => {
    const n = search.trim().toLowerCase()
    const list = items.filter((p) => (!category || p.category === category) && (!status || (status === 'beli' ? p.buy > 0 : p.status === status)) && (!n || p.name.toLowerCase().includes(n)))
    const v = { status: (p) => order[p.status] * 1e6 + p.free / Math.max(1, p.min), name: (p) => p.name, value: (p) => p.value, margin: (p) => p.margin }[sort.key]
    return list.toSorted((a, b) => { const x = v(a), y = v(b); return (typeof x === 'string' ? x.localeCompare(y, 'id') : x - y) * sort.dir })
  })
  const count = (s) => items.filter((p) => (s === 'beli' ? p.buy > 0 : p.status === s)).length
  const toBuy = items.filter((p) => p.buy > 0)
  const buyTotal = toBuy.reduce((a, p) => a + p.buyCost, 0)
  const stockValue = items.reduce((a, p) => a + p.value, 0)
  const by = (key) => (sort = { key, dir: sort.key === key ? -sort.dir : key === 'value' || key === 'margin' ? -1 : 1 })
  async function copy() {
    const text = 'Daftar belanja AJT Elektronik\n' + toBuy.map((p) => `- ${p.name}: ${p.buy} ${p.unit}`).join('\n')
    try { await navigator.clipboard.writeText(text); copied = 'Tersalin' } catch { copied = 'Tidak bisa menyalin di sini' }
    setTimeout(() => (copied = ''), 2500)
  }
</script>

{#snippet sortBtn(key, label)}
  <button onclick={() => by(key)} aria-label="Urutkan menurut {label}">{label}{#if sort.key === key}<Icon name={sort.dir < 0 ? 'down' : 'up'} size={16} />{/if}</button>
{/snippet}

<div class="chips" role="group" aria-label="Status stok">
  {#each [['', 'Semua', items.length], ['habis', 'Habis', count('habis')], ['menipis', 'Menipis', count('menipis')], ['aman', 'Aman', count('aman')], ['beli', 'Perlu dibeli', count('beli')]] as [k, l, n]}
    <button class="chip" aria-pressed={status === k} onclick={() => (status = k)}>{#if status === k}<Icon name="check" size={18} />{/if}{l} <span class="n">{n}</span></button>
  {/each}
</div>

<div class="toolbar">
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari nama barang" bind:value={search} /></label>
  <label class="field sel"><select bind:value={category} aria-label="Kategori"><option value="">Semua kategori</option>{#each cats as c}<option>{c}</option>{/each}</select></label>
  <span class="muted t-body-s total">Nilai stok {rp(stockValue)} (harga modal)</span>
</div>

{#if status === 'beli' || status === 'habis' || status === 'menipis'}
  <section class="card buy" aria-label="Daftar belanja">
    <span class="ic"><Icon name="cart" size={20} /></span>
    <div><b>Perkiraan belanja {rp(buyTotal)}</b><small class="muted">{toBuy.length} barang, sampai dua kali stok minimum, dengan harga modal rata-rata</small></div>
    <button class="btn tonal" onclick={copy}><Icon name={copied === 'Tersalin' ? 'check' : 'copy'} />{copied || 'Salin daftar belanja'}</button>
  </section>
{/if}

<section class="card dl stok-dl" aria-label="Daftar stok">
  <div class="dl-head"><span>{@render sortBtn('name', 'Barang')}</span><span>{@render sortBtn('status', 'Tersedia')}</span><span class="r c-opt">Ditahan servis</span><span class="r">Harga jual</span><span class="r c-opt">{@render sortBtn('margin', 'Margin')}</span><span class="r">{status === 'beli' ? 'Saran beli' : ''}{#if status !== 'beli'}{@render sortBtn('value', 'Nilai stok')}{/if}</span></div>
  {#each rows as p (p.name)}
    <button class="dl-row" aria-current={selName === p.name} onclick={() => (selName = p.name)}>
      <span class="m-main"><span class="strong">{p.name}</span><small>{p.category}{p.reserved ? ` · ${p.reserved} ditahan servis` : ''}</small></span>
      <span class="m-num avail">
        <span class="line"><b class="tone-{tone[p.status]}">{p.status === 'habis' ? 'Habis' : `${p.free} ${p.unit}`}</b><small class="hide-m">min {p.min}</small></span>
        <span class="meter hide-m"><i class={tone[p.status]} style="width:{Math.min(100, (Math.max(0, p.free) / (p.min * 2)) * 100)}%"></i></span>
      </span>
      <span class="r muted c-opt">{p.reserved ? `${p.reserved} ${p.unit}` : '—'}</span>
      <span class="r m-num2">{rp(p.price)}</span>
      <span class="r c-opt">{p.margin.toLocaleString('id-ID', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}%</span>
      <span class="r">{status === 'beli' ? `${p.buy} ${p.unit}` : rp(p.value)}</span>
      <span class="m-sub m-only">{p.category} · min {p.min} {p.unit}{p.reserved ? ` · ditahan ${p.reserved}` : ''}</span>
    </button>
  {:else}
    <div class="dl-empty"><b>Tidak ada barang yang cocok</b>Ganti status, kategori, atau kata pencarian.</div>
  {/each}
</section>
<p class="muted t-body-s hint">Tersedia = stok fisik dikurangi suku cadang yang ditahan untuk servis yang belum diambil. Batang penuh berarti dua kali stok minimum.</p>

{#if sel}
  {@const m = movements(sel)}
  <Sheet title={sel.name} subtitle={sel.category} onclose={() => (selName = null)}>
    <dl class="facts">
      <div><dt>Tersedia</dt><dd class="tone-{tone[sel.status]}">{sel.free} {sel.unit}</dd></div>
      <div><dt>Stok minimum</dt><dd>{sel.min} {sel.unit}</dd></div>
      <div><dt>Stok fisik</dt><dd>{sel.avail} {sel.unit}</dd></div>
      <div><dt>Ditahan servis</dt><dd>{sel.reserved} {sel.unit}</dd></div>
      <div><dt>Harga jual</dt><dd>{rp(sel.price)}</dd></div>
      <div><dt>Modal rata-rata</dt><dd>{rp(sel.cost)}</dd></div>
      <div><dt>Margin</dt><dd>{sel.margin.toLocaleString('id-ID', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}%</dd></div>
      <div><dt>Nilai stok</dt><dd>{rp(sel.value)}</dd></div>
    </dl>
    {#if sel.buy}<p class="buy-note"><Icon name="cart" size={20} />Saran beli {sel.buy} {sel.unit}, sekitar {rp(sel.buyCost)}</p>{/if}
    <h3 class="section-title">Mutasi terakhir</h3>
    <ol class="tl">
      {#each m as x}
        <li class={x.kind}><span class="dot"></span><span class="tx"><span class="strong">{kindLabel[x.kind]}</span><small>{dayLabel(x.day)}, {x.time} · {x.op}</small></span>
          <span class="q"><b class:plus={x.q > 0}>{x.q > 0 ? '+' : ''}{x.q}</b><small>sisa {x.bal}</small></span></li>
      {/each}
    </ol>
  </Sheet>
{/if}

<style>
  .chips { margin-bottom: var(--s3) }
  .stok-dl { --cols: minmax(0, 1.6fr) minmax(150px, 1fr) 96px 112px 80px 120px }
  @media (max-width: 1199px) { .stok-dl { --cols: minmax(0, 1.4fr) minmax(130px, 1fr) 104px 112px } .stok-dl :global(.c-opt) { display: none } }
  .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: var(--s3); margin-bottom: var(--s4) }
  .search { flex: 1 1 260px; max-width: 420px } .sel { width: 220px } .total { margin-left: auto }
  .buy { display: flex; align-items: center; gap: var(--s4); padding: var(--s3) var(--s4) var(--s3) var(--s5); margin-bottom: var(--s4); background: var(--warning-c); border-color: transparent; color: var(--on-warning-c) }
  .buy div { flex: 1; display: flex; flex-direction: column } .buy b { font-weight: 600 } .buy small { color: var(--on-warning-c); opacity: .85 }
  .buy .ic { width: 36px; height: 36px; border-radius: var(--r-s); background: var(--surface); display: grid; place-items: center; color: var(--warning); flex: none }
  .avail .line { display: flex; justify-content: space-between; align-items: baseline; gap: var(--s2); margin-bottom: 6px }
  .avail b { font-weight: 600 } .avail small { margin: 0 }
  .strong { font-weight: 500 }
  .hint { margin-top: var(--s2) }
  .buy-note { display: flex; align-items: center; gap: var(--s2); margin-top: var(--s3); padding: var(--s3); border-radius: var(--r-m); background: var(--warning-c); color: var(--on-warning-c); font-size: 14px }
  .tl { position: relative }
  .tl::before { content: ''; position: absolute; left: 5px; top: 14px; bottom: 14px; width: 2px; background: var(--outline-variant) }
  .tl li { display: grid; grid-template-columns: 12px minmax(0, 1fr) auto; gap: var(--s3); padding: 10px 0; position: relative }
  .tl .dot { width: 12px; height: 12px; border-radius: 50%; background: var(--surface); border: 2px solid var(--outline); margin-top: 4px }
  .tl .MASUK .dot { background: var(--success); border-color: var(--success) } .tl .SERVIS .dot { border-color: var(--info) } .tl .KOREKSI .dot { border-color: var(--warning) }
  .tx { display: flex; flex-direction: column } .tx small, .q small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .q { text-align: right; display: flex; flex-direction: column } .q b { font-weight: 600 } .q b.plus { color: var(--success) }
  @media (max-width: 599px) {
    .toolbar { gap: var(--s2) } .search { flex-basis: 100%; max-width: none } .sel { flex: 1; width: auto } .total { display: none }
    .buy { flex-wrap: wrap; padding: var(--s3) var(--s4) } .buy .btn { width: 100% }
    .hide-m { display: none } .avail .line { margin: 0 }
  }
</style>
