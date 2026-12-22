<script>
  import { fly, fade } from 'svelte/transition'
  import { catalog, movements, dayLabel, rp } from './data.js'

  const kindLabel = { MASUK: 'Barang masuk', PENJUALAN: 'Penjualan', SERVIS: 'Dipakai servis', KOREKSI: 'Koreksi', OPNAME: 'Stok opname' }
  const items = catalog.map((p) => {
    const free = p.avail - p.reserved
    return { ...p, free, status: free <= 0 ? 'habis' : free <= p.min ? 'menipis' : 'aman', value: Math.max(0, p.avail) * p.cost, margin: ((p.price - p.cost) / p.price) * 100 }
  })
  const cats = [...new Set(items.map((p) => p.category))]
  let q = $state('')
  let category = $state('')
  let status = $state('')
  let sort = $state({ key: 'status', dir: 1 })
  const deep = decodeURIComponent(location.hash.split('/')[1] || '')
  let sel = $state(items.find((p) => p.name === deep) ?? null)

  const order = { habis: 0, menipis: 1, aman: 2 }
  const rows = $derived.by(() => {
    const n = q.trim().toLowerCase()
    const list = items.filter((p) => (!category || p.category === category) && (!status || p.status === status) && (!n || p.name.toLowerCase().includes(n)))
    const val = { status: (p) => order[p.status] * 1e6 + p.free / Math.max(1, p.min), name: (p) => p.name, free: (p) => p.free, margin: (p) => p.margin, value: (p) => p.value }[sort.key]
    return list.toSorted((a, b) => { const x = val(a), y = val(b); return (typeof x === 'string' ? x.localeCompare(y) : x - y) * sort.dir })
  })
  const count = (s) => items.filter((p) => p.status === s).length
  const total = items.reduce((a, p) => a + p.value, 0)
  const by = (key) => (sort = { key, dir: sort.key === key ? -sort.dir : 1 })
  const arrow = (key) => (sort.key === key ? (sort.dir > 0 ? '↑' : '↓') : '')
  const pct = (n) => Math.round(n) + '%'
  const onKey = (e) => e.key === 'Escape' && (sel = null)
</script>

<svelte:window onkeydown={onKey} />

<header class="ph"><h1>Stok</h1><span class="muted">{items.length} barang · nilai stok {rp(total)} (harga modal)</span></header>

<div class="status" role="radiogroup" aria-label="Status stok">
  {#each [['', 'Semua', items.length], ['habis', 'Habis', count('habis')], ['menipis', 'Menipis', count('menipis')], ['aman', 'Aman', count('aman')]] as [k, l, n]}
    <button role="radio" aria-checked={status === k} class="st {k}" class:on={status === k} onclick={() => (status = k)}><b>{n}</b>{l}</button>
  {/each}
</div>

<div class="tools">
  <input type="search" placeholder="Cari nama barang" bind:value={q} aria-label="Cari barang" />
  <div class="cats">
    <button class:on={!category} onclick={() => (category = '')}>Semua kategori</button>
    {#each cats as c}<button class:on={category === c} onclick={() => (category = category === c ? '' : c)}>{c}</button>{/each}
  </div>
</div>

<section class="table-wrap">
  <table>
    <thead><tr>
      <th><button onclick={() => by('name')}>Barang {arrow('name')}</button></th>
      <th><button onclick={() => by('status')}>Tersedia {arrow('status')}</button></th>
      <th class="n hide-sm">Ditahan servis</th>
      <th class="n hide-sm">Harga jual</th>
      <th class="n hide-sm"><button onclick={() => by('margin')}>Margin {arrow('margin')}</button></th>
      <th class="n hide-sm"><button onclick={() => by('value')}>Nilai stok {arrow('value')}</button></th>
    </tr></thead>
    <tbody>
      {#each rows as p (p.name)}
        <tr tabindex="0" class:on={sel?.name === p.name} onclick={() => (sel = p)} onkeydown={(e) => e.key === 'Enter' && (sel = p)}>
          <td><span class="nm">{p.name}</span><small>{p.category}</small></td>
          <td class="av">
            <div class="row"><b class={p.status}>{p.status === 'habis' ? 'Habis' : `${p.free} ${p.unit}`}</b><small>min {p.min}</small></div>
            <span class="meter"><i class={p.status} style="width:{Math.min(100, Math.max(0, p.free) / (p.min * 2) * 100)}%"></i><em style="left:50%"></em></span>
          </td>
          <td class="n hide-sm">{p.reserved ? `${p.reserved} ${p.unit}` : '—'}</td>
          <td class="n hide-sm">{rp(p.price)}</td>
          <td class="n hide-sm">{pct(p.margin)}</td>
          <td class="n hide-sm">{rp(p.value)}</td>
        </tr>
      {:else}
        <tr><td colspan="6" class="empty">Tidak ada barang yang cocok.</td></tr>
      {/each}
    </tbody>
  </table>
</section>
<p class="muted note">Garis tipis di batang menandai stok minimum. Batang penuh berarti dua kali minimum atau lebih.</p>

{#if sel}
  {@const m = movements(sel)}
  <div class="scrim" transition:fade={{ duration: 150 }} onclick={() => (sel = null)} role="presentation"></div>
  <aside class="drawer" transition:fly={{ x: 40, duration: 220 }} aria-label="Detail {sel.name}">
    <div class="dh"><div><h2>{sel.name}</h2><span class="muted">{sel.category}</span></div><button class="x" onclick={() => (sel = null)} aria-label="Tutup">✕</button></div>
    <dl class="facts">
      <div><dt>Tersedia</dt><dd class={sel.status}>{sel.free} {sel.unit}</dd></div>
      <div><dt>Stok fisik</dt><dd>{sel.avail} {sel.unit}</dd></div>
      <div><dt>Ditahan servis</dt><dd>{sel.reserved} {sel.unit}</dd></div>
      <div><dt>Minimum</dt><dd>{sel.min} {sel.unit}</dd></div>
      <div><dt>Harga jual</dt><dd>{rp(sel.price)}</dd></div>
      <div><dt>Modal rata-rata</dt><dd>{rp(sel.cost)}</dd></div>
      <div><dt>Margin</dt><dd>{pct(sel.margin)}</dd></div>
      <div><dt>Nilai stok</dt><dd>{rp(sel.value)}</dd></div>
    </dl>
    <h3>Mutasi terakhir</h3>
    <ol class="tl">
      {#each m as x}
        <li class={x.kind}><span class="dot"></span>
          <div><b>{kindLabel[x.kind]}</b><small>{dayLabel(x.day)}, {x.time} · {x.op}</small></div>
          <div class="q"><b class:plus={x.q > 0}>{x.q > 0 ? '+' : ''}{x.q}</b><small>sisa {x.bal}</small></div>
        </li>
      {/each}
    </ol>
  </aside>
{/if}

<style>
  .ph { display: flex; align-items: baseline; gap: 14px; flex-wrap: wrap }
  h1 { font-size: 26px; font-weight: 760; letter-spacing: -.02em }
  .status { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin: 14px 0 10px }
  .st { all: unset; cursor: pointer; display: flex; flex-direction: column; padding: 12px 16px; border-radius: 16px; background: var(--surf); border: 1px solid var(--olv); font-size: 13px; color: var(--muted); font-weight: 550 }
  .st b { font-size: 24px; font-weight: 760; color: var(--text); line-height: 1.1 }
  .st.habis b { color: var(--bad) } .st.menipis b { color: var(--warn) } .st.aman b { color: var(--ok) }
  .st.on { border-color: var(--pri); box-shadow: inset 0 0 0 1px var(--pri) } .st:focus-visible { outline: 2px solid var(--pri) }
  .tools { display: grid; gap: 10px; margin-bottom: 14px }
  input[type=search] { font: inherit; font-size: 14px; height: 40px; padding: 0 12px; border-radius: 12px; border: 1px solid var(--olv); background: var(--surf); color: var(--text); max-width: 420px }
  .cats { display: flex; gap: 6px; overflow-x: auto; padding-bottom: 2px }
  .cats button { border: 1px solid var(--olv); background: var(--surf); border-radius: 999px; padding: 6px 12px; font-size: 13px; white-space: nowrap; cursor: pointer; color: var(--muted); font-weight: 550 }
  .cats button.on { background: var(--sec); color: var(--onsec); border-color: transparent }
  section { background: var(--surf); border: 1px solid var(--olv); border-radius: 22px; overflow: hidden; padding: 0 }
  table { width: 100%; border-collapse: collapse; font-size: 14px }
  th { text-align: left; font-size: 12.5px; font-weight: 600; color: var(--muted); padding: 11px 14px; border-bottom: 1px solid var(--olv); white-space: nowrap }
  th button { all: unset; cursor: pointer }
  td { padding: 10px 14px; border-bottom: 1px solid var(--olv) }
  tbody tr { cursor: pointer; transition: background .15s } tbody tr:hover, tr.on { background: var(--bg) }
  tbody tr:focus-visible { outline: 2px solid var(--pri); outline-offset: -2px }
  .n { text-align: right; white-space: nowrap }
  .nm { font-weight: 600; display: block } td small { font-size: 12px; color: var(--muted) }
  .av { min-width: 150px }
  .av .row { display: flex; justify-content: space-between; gap: 8px; align-items: baseline }
  .habis { color: var(--bad) } .menipis { color: var(--warn) }
  .meter { position: relative; display: block; height: 6px; border-radius: 3px; background: var(--sec); margin-top: 5px }
  .meter i { display: block; height: 100%; border-radius: 3px; background: var(--ok) }
  .meter i.menipis { background: var(--warn) } .meter i.habis { background: var(--bad) }
  .meter em { position: absolute; top: -3px; width: 2px; height: 12px; background: var(--muted); border-radius: 1px; opacity: .6 }
  .empty { text-align: center; color: var(--muted); padding: 28px }
  .note { margin-top: 8px; font-size: 12.5px }
  .scrim { position: fixed; inset: 0; background: color-mix(in oklab, var(--text) 25%, transparent); z-index: 20 }
  .drawer { position: fixed; top: 0; right: 0; bottom: 0; width: min(420px, 100%); background: var(--surf); z-index: 21; padding: 22px; overflow-y: auto; border-left: 1px solid var(--olv) }
  .dh { display: flex; justify-content: space-between; gap: 12px } .dh h2 { font-size: 20px; font-weight: 720 }
  .x { border: 0; background: var(--sec); border-radius: 50%; width: 36px; height: 36px; cursor: pointer; flex: none }
  .facts { display: grid; grid-template-columns: 1fr 1fr; gap: 1px; background: var(--olv); border: 1px solid var(--olv); border-radius: 14px; overflow: hidden; margin: 18px 0 }
  .facts div { background: var(--surf); padding: 10px 14px } dt { font-size: 12px; color: var(--muted) } dd { margin: 0; font-weight: 680; font-size: 16px }
  h3 { font-size: 13px; font-weight: 600; color: var(--muted); margin: 0 0 8px }
  .tl { list-style: none; margin: 0; padding: 0; position: relative }
  .tl::before { content: ''; position: absolute; left: 5px; top: 10px; bottom: 10px; width: 2px; background: var(--olv) }
  .tl li { display: grid; grid-template-columns: 12px minmax(0, 1fr) auto; gap: 12px; padding: 9px 0; font-size: 14px; position: relative }
  .tl small { display: block; font-size: 12px; color: var(--muted) }
  .dot { width: 12px; height: 12px; border-radius: 50%; background: var(--surf); border: 2px solid var(--muted); margin-top: 4px }
  .MASUK .dot { border-color: var(--ok); background: var(--ok) } .SERVIS .dot { border-color: var(--info) } .KOREKSI .dot { border-color: var(--warn) }
  .q { text-align: right } .q b.plus { color: var(--ok) }
  @media (max-width: 700px) {
    .hide-sm { display: none } .av { min-width: 0; width: 45% } .status { grid-template-columns: 1fr 1fr } td, th { padding: 10px }
    .drawer { top: auto; height: 82vh; width: 100%; border-left: 0; border-radius: 22px 22px 0 0 }
  }
</style>
