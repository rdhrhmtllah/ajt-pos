<script>
  import { fly, fade } from 'svelte/transition'
  import { customers, rp } from './data.js'

  const stLabel = { RECEIVED: 'Diterima', WORKING: 'Dikerjakan', WAITING: 'Menunggu persetujuan', READY: 'Siap diambil', COLLECTED: 'Sudah diambil' }
  const stTone = { WORKING: 'info', WAITING: 'warn', READY: 'ok' }
  const rows0 = customers.map((c) => ({
    ...c,
    n: c.visits.length,
    spent: c.visits.filter((v) => v.st === 'COLLECTED').reduce((a, v) => a + (v.price || 0), 0),
    active: c.visits.find((v) => v.st !== 'COLLECTED'),
    last: c.visits[0].d,
  }))
  let q = $state('')
  let filter = $state('')
  let sort = $state('n')
  let sel = $state(null)
  const rows = $derived(rows0
    .filter((c) => (!filter || (filter === 'aktif' ? c.active : filter === 'setia' ? c.n >= 3 : !c.active)) &&
      (!q.trim() || [c.name, c.phone, c.address].join(' ').toLowerCase().includes(q.trim().toLowerCase())))
    .toSorted((a, b) => (sort === 'name' ? a.name.localeCompare(b.name) : sort === 'spent' ? b.spent - a.spent : b.n - a.n)))
  const counts = { all: rows0.length, aktif: rows0.filter((c) => c.active).length, setia: rows0.filter((c) => c.n >= 3).length }
  const wa = (p) => 'https://wa.me/62' + p.replace(/\D/g, '').replace(/^0/, '')
  const onKey = (e) => e.key === 'Escape' && (sel = null)
</script>

<svelte:window onkeydown={onKey} />

<div class="u-head"><div><h1>Pelanggan</h1><p>Diambil dari tiket servis. Penjualan di kasir tidak mencatat nama pembeli.</p></div></div>

<div class="kpis">
  <button class:on={!filter} onclick={() => (filter = '')}><b>{counts.all}</b>Semua pelanggan</button>
  <button class:on={filter === 'aktif'} onclick={() => (filter = 'aktif')}><b>{counts.aktif}</b>Punya servis berjalan</button>
  <button class:on={filter === 'setia'} onclick={() => (filter = 'setia')}><b>{counts.setia}</b>Datang 3 kali atau lebih</button>
</div>

<div class="u-tools">
  <input class="u-search" type="search" placeholder="Cari nama, nomor HP, atau alamat" bind:value={q} aria-label="Cari pelanggan" />
  <select class="u-select" bind:value={sort} aria-label="Urutkan">
    <option value="n">Paling sering servis</option><option value="spent">Belanja servis terbanyak</option><option value="name">Nama A–Z</option>
  </select>
</div>

<div class="u-panel flush">
  <table class="u-table">
    <thead><tr><th>Pelanggan</th><th class="hide-sm">Alamat</th><th class="n">Servis</th><th class="n hide-sm">Total dibayar</th><th>Sekarang</th></tr></thead>
    <tbody>
      {#each rows as c (c.name)}
        <tr class="click" tabindex="0" onclick={() => (sel = c)} onkeydown={(e) => e.key === 'Enter' && (sel = c)}>
          <td><span class="av" aria-hidden="true">{c.name.replace(/^(Pak|Bu) /, '')[0]}</span><span class="nm"><b>{c.name}</b><small>{c.phone}</small></span></td>
          <td class="hide-sm">{c.address}</td>
          <td class="n">{c.n}×{#if c.n >= 3}<span class="star" title="Pelanggan setia">★</span>{/if}</td>
          <td class="n hide-sm">{rp(c.spent)}</td>
          <td>{#if c.active}<span class="u-chip {stTone[c.active.st] ?? ''}">{stLabel[c.active.st]}</span><small>{c.active.device}</small>{:else}<small>terakhir {c.last}</small>{/if}</td>
        </tr>
      {:else}<tr><td colspan="5" class="u-empty">Tidak ada pelanggan yang cocok.</td></tr>{/each}
    </tbody>
  </table>
</div>

{#if sel}
  <div class="u-scrim" transition:fade={{ duration: 150 }} onclick={() => (sel = null)} role="presentation"></div>
  <aside class="u-drawer" transition:fly={{ x: 40, duration: 220 }} aria-label="Pelanggan {sel.name}">
    <div class="dh"><div><h2>{sel.name}</h2><span class="muted">{sel.address}</span></div><button class="u-close" onclick={() => (sel = null)} aria-label="Tutup">✕</button></div>
    <div class="acts"><a class="u-btn pri" href={wa(sel.phone)} target="_blank" rel="noopener">Kirim WhatsApp</a><span class="muted">{sel.phone}</span></div>
    <dl class="u-facts">
      <div><dt>Servis</dt><dd>{sel.n} kali</dd></div>
      <div><dt>Total dibayar</dt><dd>{rp(sel.spent)}</dd></div>
    </dl>
    <h3>Riwayat servis</h3>
    <ol class="hist">
      {#each sel.visits as v}
        <li><div><b>{v.device}</b><small>{v.d}</small></div>
          <div class="r"><span class="u-chip {stTone[v.st] ?? ''}">{stLabel[v.st]}</span><small>{v.price ? rp(v.price) : 'belum ada harga'}</small></div></li>
      {/each}
    </ol>
  </aside>
{/if}

<style>
  .kpis { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; margin-bottom: 12px }
  .kpis button { all: unset; cursor: pointer; display: flex; flex-direction: column; padding: 12px 16px; border-radius: 16px; background: var(--surf); border: 1px solid var(--olv); font-size: 13px; color: var(--muted); font-weight: 550 }
  .kpis b { font-size: 24px; font-weight: 760; color: var(--text); line-height: 1.1 }
  .kpis button.on { border-color: var(--pri); box-shadow: inset 0 0 0 1px var(--pri) }
  .kpis button:focus-visible { outline: 2px solid var(--pri) }
  td:first-child { display: flex; align-items: center; gap: 10px }
  .av { width: 34px; height: 34px; border-radius: 50%; background: var(--pc); color: var(--onpc); display: grid; place-items: center; font-weight: 700; font-size: 14px; flex: none }
  .nm { display: flex; flex-direction: column }
  .star { color: var(--warn); margin-left: 4px }
  .acts { display: flex; align-items: center; gap: 12px; margin-bottom: 14px }
  .hist { list-style: none; margin: 0; padding: 0 }
  .hist li { display: flex; justify-content: space-between; gap: 10px; padding: 10px 0; font-size: 14px }
  .hist li + li { border-top: 1px solid var(--olv) }
  .hist small { display: block; font-size: 12px; color: var(--muted) }
  .r { text-align: right }
  @media (max-width: 700px) { .kpis { grid-template-columns: 1fr 1fr 1fr } .kpis button { padding: 10px 12px; font-size: 12px } .kpis b { font-size: 20px } }
</style>
