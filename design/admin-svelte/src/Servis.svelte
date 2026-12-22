<script>
  import { fly, fade } from 'svelte/transition'
  import { STAGES, tickets, technicians, collected, rp } from './data.js'

  let q = $state('')
  let tech = $state('')
  let tab = $state('WORKING') // untuk layar HP: satu tahap per layar
  const deep = Number(location.hash.split('/')[1])
  let sel = $state(tickets.find((t) => t.id === deep) ?? null)

  const tone = (d) => (d >= 7 ? 'bad' : d >= 3 ? 'warn' : '')
  const list = $derived(tickets.filter((t) => (!tech || t.tech === tech) &&
    (!q.trim() || [t.customer, t.device, t.phone, t.complaint].join(' ').toLowerCase().includes(q.trim().toLowerCase()))))
  const col = (k) => list.filter((t) => t.stage === k).toSorted((a, b) => b.age - a.age)
  const label = (k) => STAGES.find((s) => s.key === k)?.label ?? 'Sudah diambil'
  const ago = (d) => (d === 0 ? 'hari ini' : d === 1 ? 'kemarin' : `${d} hari lalu`)
  const onKey = (e) => e.key === 'Escape' && (sel = null)
</script>

<svelte:window onkeydown={onKey} />

<div class="u-head">
  <div><h1>Servis</h1><p>{tickets.length} perangkat di toko · {collected.count} diambil bulan {collected.month} ({rp(collected.income)})</p></div>
</div>
<div class="u-tools">
  <input class="u-search" type="search" placeholder="Cari pelanggan, nomor HP, perangkat, atau keluhan" bind:value={q} aria-label="Cari tiket" />
  <select class="u-select" bind:value={tech} aria-label="Teknisi"><option value="">Semua teknisi</option>{#each technicians as t}<option>{t}</option>{/each}</select>
</div>

<div class="tabs" role="tablist">
  {#each STAGES as s}<button role="tab" aria-selected={tab === s.key} class:on={tab === s.key} onclick={() => (tab = s.key)}>{s.label} <b>{col(s.key).length}</b></button>{/each}
</div>

<div class="board">
  {#each STAGES as s, i}
    <section class="lane {s.key}" class:show={tab === s.key} aria-label={s.label}>
      <header><span class="num">{i + 1}</span><h2>{s.label}</h2><b>{col(s.key).length}</b></header>
      {#each col(s.key) as t (t.id)}
        <button class="card" onclick={() => (sel = t)} in:fade={{ duration: 120 }}>
          <div class="top-row"><b>{t.device}</b><span class="age {tone(t.age)}">{t.age} hr</span></div>
          <span class="cust">{t.customer}</span>
          <span class="cmp">{t.complaint}</span>
          <div class="foot">
            <span>{t.tech ? `Teknisi ${t.tech}` : 'Belum ada teknisi'}</span>
            <span class="price">{t.price ? rp(t.price) : t.estimate ? `±${rp(t.estimate)}` : '—'}</span>
          </div>
        </button>
      {:else}
        <p class="none">Kosong</p>
      {/each}
    </section>
  {/each}
</div>
<p class="note muted">Umur di kartu = berapa hari tiket berada di tahap ini. Kuning 3–6 hari, merah 7 hari atau lebih.</p>

{#if sel}
  {@const parts = sel.parts.reduce((a, p) => a + p.q * p.cost, 0)}
  <div class="u-scrim" transition:fade={{ duration: 150 }} onclick={() => (sel = null)} role="presentation"></div>
  <aside class="u-drawer" transition:fly={{ x: 40, duration: 220 }} aria-label="Tiket {sel.device}">
    <div class="dh"><div><h2>{sel.device}</h2><span class="u-chip {sel.stage === 'READY' ? 'ok' : sel.stage === 'WAITING' ? 'warn' : sel.stage === 'WORKING' ? 'info' : ''}">{label(sel.stage)}</span></div>
      <button class="u-close" onclick={() => (sel = null)} aria-label="Tutup">✕</button></div>
    <dl class="u-facts">
      <div><dt>Pelanggan</dt><dd>{sel.customer}</dd></div>
      <div><dt>Nomor HP</dt><dd>{sel.phone}</dd></div>
      <div class="wide"><dt>Keluhan</dt><dd>{sel.complaint}</dd></div>
      <div><dt>Teknisi</dt><dd>{sel.tech || '—'}</dd></div>
      <div><dt>Masuk</dt><dd>{ago(sel.inDays)}</dd></div>
      <div><dt>Perkiraan</dt><dd>{sel.estimate ? rp(sel.estimate) : '—'}</dd></div>
      <div><dt>Harga disetujui</dt><dd>{sel.price ? rp(sel.price) : '—'}</dd></div>
    </dl>
    <h3>Perjalanan tiket</h3>
    <ol class="tl">
      {#each sel.history as h, i}
        <li class:now={i === sel.history.length - 1}><span class="dot"></span><div><b>{label(h.k)}</b><small>{ago(h.day)}</small></div></li>
      {/each}
      {#if sel.stage !== 'READY'}<li class="next"><span class="dot"></span><div><b>{label(STAGES[STAGES.findIndex((s) => s.key === sel.stage) + 1].key)}</b><small>berikutnya</small></div></li>{/if}
    </ol>
    <h3>Suku cadang</h3>
    {#if sel.parts.length}
      <table class="u-table"><tbody>{#each sel.parts as p}<tr><td>{p.name}<small>{p.q} pcs × {rp(p.cost)}</small></td><td class="n">{rp(p.q * p.cost)}</td></tr>{/each}</tbody></table>
      {#if sel.price}<p class="profit">Laba servis kira-kira <b>{rp(sel.price - parts)}</b> (harga − suku cadang)</p>{/if}
    {:else}<p class="muted">Belum ada suku cadang dipakai.</p>{/if}
  </aside>
{/if}

<style>
  .tabs { display: none; gap: 6px; overflow-x: auto; margin-bottom: 12px }
  .tabs button { border: 1px solid var(--olv); background: var(--surf); border-radius: 999px; padding: 7px 12px; font-size: 13px; font-weight: 550; white-space: nowrap; cursor: pointer; color: var(--muted) }
  .tabs button.on { background: var(--sec); color: var(--onsec); border-color: transparent }
  .board { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; align-items: start }
  .lane { background: var(--sec); border-radius: 20px; padding: 10px; display: grid; gap: 8px; min-height: 200px; border-top: 4px solid var(--olv) }
  .lane.WORKING { border-top-color: var(--info) } .lane.WAITING { border-top-color: var(--warn) } .lane.READY { border-top-color: var(--ok) }
  .lane header { display: flex; align-items: center; gap: 8px; padding: 4px 6px 6px }
  .lane h2 { font-size: 14px; font-weight: 650; flex: 1 }
  .lane header b { font-size: 13px; color: var(--muted) }
  .num { width: 22px; height: 22px; border-radius: 50%; display: grid; place-items: center; font-size: 11.5px; font-weight: 700; background: var(--surf); color: var(--muted) }
  .card { all: unset; box-sizing: border-box; display: grid; gap: 3px; background: var(--surf); border-radius: 14px; padding: 12px 13px; cursor: pointer; border: 1px solid transparent; transition: border-color .15s, transform .15s }
  .card:hover { border-color: color-mix(in oklab, var(--pri) 40%, transparent) }
  .card:focus-visible { outline: 2px solid var(--pri) }
  .top-row { display: flex; justify-content: space-between; gap: 8px; align-items: start; font-size: 14px }
  .age { font-size: 11.5px; font-weight: 700; padding: 2px 7px; border-radius: 6px; background: var(--sec); color: var(--muted); white-space: nowrap }
  .age.warn { background: var(--warnc); color: var(--warn) } .age.bad { background: var(--badc); color: var(--bad) }
  .cust { font-size: 13px; font-weight: 550 }
  .cmp { font-size: 12.5px; color: var(--muted); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden }
  .foot { display: flex; justify-content: space-between; gap: 8px; font-size: 12px; color: var(--muted); margin-top: 6px; padding-top: 8px; border-top: 1px dashed var(--olv) }
  .price { color: var(--text); font-weight: 650 }
  .none { text-align: center; color: var(--muted); font-size: 13px; margin: 20px 0 }
  .note { margin-top: 10px; font-size: 12.5px }
  .tl { list-style: none; margin: 0; padding: 0; position: relative }
  .tl::before { content: ''; position: absolute; left: 5px; top: 10px; bottom: 10px; width: 2px; background: var(--olv) }
  .tl li { display: grid; grid-template-columns: 12px 1fr; gap: 12px; padding: 7px 0; font-size: 14px; position: relative }
  .tl small { display: block; font-size: 12px; color: var(--muted) }
  .dot { width: 12px; height: 12px; border-radius: 50%; background: var(--pri); margin-top: 4px }
  .tl li.now .dot { box-shadow: 0 0 0 4px var(--pc) }
  .tl li.next { opacity: .55 } .tl li.next .dot { background: var(--surf); border: 2px dashed var(--muted); box-sizing: border-box }
  .profit { font-size: 13px; color: var(--muted); margin-top: 8px } .profit b { color: var(--ok) }
  @media (max-width: 1000px) {
    .tabs { display: flex } .board { grid-template-columns: minmax(0, 1fr) }
    .lane { display: none } .lane.show { display: grid } .lane header { display: none }
  }
</style>
