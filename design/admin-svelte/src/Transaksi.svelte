<script>
  import { slide } from 'svelte/transition'
  import { pastSales, dayLabel, rp, hhmm } from './data.js'
  let { sales } = $props()

  let range = $state('hari')
  let op = $state('')
  let q = $state('')
  let showVoid = $state(true)
  let sort = $state({ key: 'time', dir: -1 })
  let open = $state(Number(location.hash.split('/')[1]) || null)

  const ranges = [['hari', 'Hari ini'], ['kemarin', 'Kemarin'], ['7', '7 hari']]
  const all = $derived([...sales, ...pastSales])
  const inRange = $derived(all.filter((s) => (range === 'hari' ? s.day === 0 : range === 'kemarin' ? s.day === 1 : true)))
  const rows = $derived.by(() => {
    const needle = q.trim().toLowerCase()
    const list = inRange.filter((s) => (!op || s.op === op) && (showVoid || !s.voided) && (!needle || s.lines.some((l) => l.name.toLowerCase().includes(needle))))
    const val = { time: (s) => -s.day * 10000 + s.minute, total: (s) => s.total, profit: (s) => s.profit, items: (s) => s.lines.length }[sort.key]
    return list.toSorted((a, b) => (val(a) - val(b)) * sort.dir)
  })
  const valid = $derived(rows.filter((s) => !s.voided))
  const sum = $derived(valid.reduce((a, s) => ({ total: a.total + s.total, profit: a.profit + s.profit, discount: a.discount + s.discount }), { total: 0, profit: 0, discount: 0 }))
  const pay = $derived(Object.entries(valid.reduce((m, s) => ((m[s.pay] = (m[s.pay] || 0) + s.total), m), {})).sort((a, b) => b[1] - a[1]))
  const top = $derived.by(() => {
    const m = {}
    for (const s of valid) for (const l of s.lines) { m[l.name] ??= { name: l.name, unit: l.unit, q: 0, total: 0 }; m[l.name].q += l.q; m[l.name].total += l.total }
    return Object.values(m).sort((a, b) => b.total - a.total).slice(0, 5)
  })
  const margin = (s) => (s.total ? (s.profit / s.total) * 100 : 0)
  const by = (key) => (sort = { key, dir: sort.key === key ? -sort.dir : -1 })
  const arrow = (key) => (sort.key === key ? (sort.dir < 0 ? '↓' : '↑') : '')
  const pct = (n) => n.toLocaleString('id-ID', { maximumFractionDigits: 1 }) + '%'
</script>

<header class="ph">
  <h1>Transaksi</h1>
  <div class="seg" role="radiogroup" aria-label="Rentang">
    {#each ranges as [k, l]}<button role="radio" aria-checked={range === k} class:on={range === k} onclick={() => { range = k; open = null }}>{l}</button>{/each}
  </div>
</header>

<div class="tools">
  <input type="search" placeholder="Cari barang yang terjual" bind:value={q} aria-label="Cari barang" />
  <select bind:value={op} aria-label="Petugas"><option value="">Semua petugas</option><option>Rina</option><option>Dedi</option></select>
  <label class="chk"><input type="checkbox" bind:checked={showVoid} /> Tampilkan yang dibatalkan</label>
</div>

<div class="cols">
  <section class="table-wrap">
    <dl class="strip">
      <div><dt>Penjualan</dt><dd>{rp(sum.total)}</dd></div>
      <div><dt>Transaksi</dt><dd>{valid.length}{#if rows.length > valid.length}<small> +{rows.length - valid.length} batal</small>{/if}</dd></div>
      <div><dt>Rata-rata</dt><dd>{rp(valid.length ? sum.total / valid.length : 0)}</dd></div>
      <div><dt>Laba kotor</dt><dd>{rp(sum.profit)} <small class="ok">{pct(sum.total ? (sum.profit / sum.total) * 100 : 0)}</small></dd></div>
    </dl>
    <table>
      <thead><tr>
        <th><button onclick={() => by('time')}>Waktu {arrow('time')}</button></th>
        <th class="hide-sm">Petugas</th>
        <th><button onclick={() => by('items')}>Barang {arrow('items')}</button></th>
        <th class="n"><button onclick={() => by('total')}>Total {arrow('total')}</button></th>
        <th class="n hide-sm"><button onclick={() => by('profit')}>Laba {arrow('profit')}</button></th>
      </tr></thead>
      <tbody>
        {#each rows as s (s.id)}
          <tr class="r" class:void={s.voided} class:open={open === s.id} onclick={() => (open = open === s.id ? null : s.id)}
            tabindex="0" onkeydown={(e) => e.key === 'Enter' && (open = open === s.id ? null : s.id)} aria-expanded={open === s.id}>
            <td class="t">{#if range === '7'}<small>{dayLabel(s.day)}</small>{/if}{hhmm(s.minute)}</td>
            <td class="hide-sm">{s.op}</td>
            <td class="items"><span>{s.lines[0].name}{s.lines.length > 1 ? ` +${s.lines.length - 1}` : ''}</span>
              {#if s.voided}<em class="chip bad">Batal</em>{:else if s.discount}<em class="chip">Diskon</em>{/if}<small class="show-sm">{s.op} · {s.pay}</small></td>
            <td class="n tot">{rp(s.total)}</td>
            <td class="n hide-sm"><span class="m"><i style="width:{Math.min(100, margin(s) * 2.5)}%"></i></span>{rp(s.profit)}</td>
          </tr>
          {#if open === s.id}
            <tr class="detail"><td colspan="5"><div transition:slide={{ duration: 220 }}>
              <div class="meta">
                <span>{dayLabel(s.day)}, {hhmm(s.minute)}</span><span>Petugas <b>{s.op}</b></span><span>Bayar <b>{s.pay}</b></span>
                {#if s.voided}<span class="bad">Dibatalkan {s.voided.by}: {s.voided.reason}</span>{/if}
              </div>
              <table class="lines">
                <thead><tr><th>Barang</th><th class="n">Jumlah</th><th class="n">Harga</th><th class="n">Subtotal</th><th class="n hide-sm">Modal</th><th class="n hide-sm">Laba</th></tr></thead>
                <tbody>{#each s.lines as l}<tr><td>{l.name}</td><td class="n">{l.q} {l.unit}</td><td class="n">{rp(l.total / l.q)}</td><td class="n">{rp(l.total)}</td><td class="n hide-sm">{rp(l.cost)}</td><td class="n hide-sm">{rp(l.total - l.cost)}</td></tr>{/each}</tbody>
                <tfoot>
                  {#if s.discount}<tr><td colspan="3">Diskon</td><td class="n">−{rp(s.discount)}</td><td class="hide-sm"></td><td class="n hide-sm">−{rp(s.discount)}</td></tr>{/if}
                  <tr><td colspan="3">Total</td><td class="n">{rp(s.total)}</td><td class="n hide-sm">{rp(s.cost)}</td><td class="n hide-sm">{rp(s.profit)}</td></tr>
                </tfoot>
              </table>
            </div></td></tr>
          {/if}
        {:else}
          <tr><td colspan="5" class="empty">Tidak ada transaksi yang cocok. Ubah rentang atau kata pencarian.</td></tr>
        {/each}
      </tbody>
    </table>
  </section>

  <aside>
    <section>
      <h2>Cara bayar</h2>
      {#each pay as [k, v]}
        <div class="bar"><div class="row"><span>{k}</span><b>{rp(v)}</b></div><span class="track"><i style="width:{(v / Math.max(1, sum.total)) * 100}%"></i></span></div>
      {/each}
    </section>
    <section>
      <h2>Paling laku</h2>
      <ol class="best">{#each top as t}<li><span>{t.name}<small>{t.q} {t.unit}</small></span><b>{rp(t.total)}</b></li>{/each}</ol>
    </section>
  </aside>
</div>

<style>
  .ph { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap }
  h1 { font-size: 26px; font-weight: 760; letter-spacing: -.02em }
  .tools { display: flex; gap: 8px; flex-wrap: wrap; margin: 14px 0 }
  .tools input[type=search], select { font: inherit; font-size: 14px; height: 40px; padding: 0 12px; border-radius: 12px; border: 1px solid var(--olv); background: var(--surf); color: var(--text) }
  .tools input[type=search] { flex: 1 1 240px }
  .chk { display: inline-flex; align-items: center; gap: 6px; font-size: 13.5px; color: var(--muted) }
  .chk input { accent-color: var(--pri) }
  .cols { display: grid; grid-template-columns: minmax(0, 1fr) 300px; gap: 16px; align-items: start }
  section { background: var(--surf); border: 1px solid var(--olv); border-radius: 22px; padding: 18px 20px }
  .table-wrap { padding: 0; overflow: hidden }
  .strip { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); margin: 0; border-bottom: 1px solid var(--olv) }
  .strip div { padding: 14px 20px; border-left: 1px solid var(--olv) } .strip div:first-child { border-left: 0 }
  dt { font-size: 12.5px; color: var(--muted) } dd { margin: 0; font-size: 18px; font-weight: 700 } dd small { font-size: 12px; font-weight: 550; color: var(--muted) } .ok { color: var(--ok) !important }
  table { width: 100%; border-collapse: collapse; font-size: 14px }
  th { text-align: left; font-size: 12.5px; font-weight: 600; color: var(--muted); padding: 10px 14px; border-bottom: 1px solid var(--olv) }
  th button { all: unset; cursor: pointer } th button:focus-visible { outline: 2px solid var(--pri) }
  td { padding: 11px 14px; border-bottom: 1px solid var(--olv); vertical-align: middle }
  .n { text-align: right; white-space: nowrap }
  tr.r { cursor: pointer; transition: background .15s } tr.r:hover { background: var(--bg) } tr.r:focus-visible { outline: 2px solid var(--pri); outline-offset: -2px }
  tr.open { background: var(--sec) !important }
  tr.void td { color: var(--muted) } tr.void .tot { text-decoration: line-through }
  .t small { display: block; font-size: 11.5px; color: var(--muted) }
  .items span { font-weight: 550 } .items small { display: none }
  .tot { font-weight: 650 }
  .chip { font-style: normal; font-size: 11px; font-weight: 600; padding: 2px 7px; border-radius: 6px; background: var(--sec); color: var(--onsec); margin-left: 6px }
  .chip.bad { background: var(--badc); color: var(--bad) }
  .m { display: inline-block; width: 44px; height: 5px; border-radius: 3px; background: var(--sec); margin-right: 8px; vertical-align: middle; overflow: hidden }
  .m i { display: block; height: 100%; background: var(--ok) }
  .detail td { padding: 0; background: var(--sec) }
  .detail > td > div { padding: 4px 18px 16px }
  .meta { display: flex; flex-wrap: wrap; gap: 6px 18px; font-size: 13px; color: var(--muted); margin-bottom: 8px }
  .meta b { color: var(--text) } .bad { color: var(--bad) }
  .lines { background: var(--surf); border-radius: 12px; overflow: hidden; font-size: 13.5px }
  .lines th, .lines td { padding: 8px 12px } .lines tfoot td { font-weight: 650; border-bottom: 0 }
  .empty { color: var(--muted); text-align: center; padding: 28px }
  aside { display: grid; gap: 16px }
  h2 { font-size: 15px; font-weight: 650; margin-bottom: 10px }
  .bar { margin: 10px 0 } .row { display: flex; justify-content: space-between; font-size: 14px }
  .track { display: block; height: 6px; border-radius: 3px; background: var(--sec); margin-top: 5px; overflow: hidden } .track i { display: block; height: 100%; background: var(--pri); border-radius: 3px }
  .best { margin: 0; padding: 0; list-style: none; counter-reset: n }
  .best li { display: flex; justify-content: space-between; gap: 8px; padding: 8px 0; font-size: 14px; counter-increment: n }
  .best li + li { border-top: 1px solid var(--olv) }
  .best span::before { content: counter(n) '. '; color: var(--muted) }
  .best small { display: block; font-size: 12px; color: var(--muted); padding-left: 1.2em }
  @media (max-width: 1100px) { .cols { grid-template-columns: minmax(0, 1fr) } aside { grid-template-columns: 1fr 1fr } }
  @media (max-width: 700px) {
    .hide-sm { display: none } .items small { display: block; font-size: 12px; color: var(--muted) }
    .strip { grid-template-columns: 1fr 1fr } .strip div:nth-child(3) { border-left: 0 } .strip div:nth-child(n+3) { border-top: 1px solid var(--olv) }
    .strip div { padding: 12px 14px } td, th { padding: 10px } aside { grid-template-columns: 1fr }
  }
</style>
