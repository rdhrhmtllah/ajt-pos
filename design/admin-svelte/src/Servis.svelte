<script>
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import { tickets, STAGES, collected, rp } from './data.js'
  let { id = '', q: query = {} } = $props()

  const open = STAGES.filter((s) => s.key !== 'COLLECTED')
  const label = Object.fromEntries(STAGES.map((s) => [s.key, s.label]))
  const tone = { RECEIVED: 'received', WORKING: 'info', WAITING: 'warning', READY: 'success' }
  const ageTone = (a) => (a >= 7 ? 'danger' : a >= 3 ? 'warning' : '')
  let stage = $state(open.some((s) => s.key === query.t) ? query.t : '')
  let search = $state('')
  let selId = $state(Number(id) || null)
  const sel = $derived(tickets.find((t) => t.id === selId))

  const list = $derived.by(() => {
    const n = search.trim().toLowerCase()
    return tickets.filter((t) => (!n || `${t.customer} ${t.device} ${t.phone}`.toLowerCase().includes(n)))
  })
  const lanes = $derived(open.filter((s) => !stage || s.key === stage).map((s) => ({ ...s, items: list.filter((t) => t.stage === s.key).toSorted((a, b) => b.age - a.age) })))
  const waitingValue = tickets.filter((t) => t.stage === 'WAITING').reduce((a, t) => a + t.price, 0)
  const readyValue = tickets.filter((t) => t.stage === 'READY').reduce((a, t) => a + t.price, 0)
  const reservedParts = tickets.reduce((a, t) => a + t.parts.reduce((b, p) => b + p.q * p.cost, 0), 0)
  const late = tickets.filter((t) => t.age >= 7).length
  const days = (d) => (d === 0 ? 'hari ini' : `${d} hari`)
</script>

<section class="card summary" aria-label="Ringkasan servis">
  <div><span>Di toko</span><b>{tickets.length} perangkat</b><small class:tone-danger={late}>{late ? `${late} lewat 7 hari` : 'semua di bawah 7 hari'}</small><small>suku cadang ditahan {rp(reservedParts)}</small></div>
  <div><span>Siap diambil</span><b>{rp(readyValue)}</b><small>uang menunggu dijemput</small></div>
  <div><span>Menunggu persetujuan</span><b>{rp(waitingValue)}</b><small>harga sudah disampaikan</small></div>
  <div><span>Diambil bulan ini</span><b>{rp(collected.income)}</b><small>{collected.count} perangkat</small></div>
</section>

<div class="toolbar">
  <div class="chips" role="group" aria-label="Tahap">
    <button class="chip" aria-pressed={stage === ''} onclick={() => (stage = '')}>{#if !stage}<Icon name="check" size={18} />{/if}Semua <span class="n">{tickets.length}</span></button>
    {#each open as s}<button class="chip" aria-pressed={stage === s.key} onclick={() => (stage = stage === s.key ? '' : s.key)}>{#if stage === s.key}<Icon name="check" size={18} />{/if}{s.label} <span class="n">{tickets.filter((t) => t.stage === s.key).length}</span></button>{/each}
  </div>
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari pelanggan, perangkat, nomor HP" bind:value={search} /></label>
</div>

<div class="board" style="--n:{lanes.length}">
  {#each lanes as l (l.key)}
    <section class="lane" aria-labelledby="lane-{l.key}">
      <header><span class="badge {tone[l.key]}">{l.label}</span><span class="muted t-body-s" id="lane-{l.key}">{l.items.length} perangkat</span></header>
      {#each l.items as t (t.id)}
        <button class="ticket card" aria-current={selId === t.id} onclick={() => (selId = t.id)}>
          <span class="row"><b>{t.device}</b>{#if t.age >= 3}<span class="badge {ageTone(t.age)}"><Icon name="clock" size={14} />{t.age} hari</span>{/if}</span>
          <span class="muted t-body-s">{t.complaint}</span>
          <span class="row foot"><span>{t.customer}</span><span class="muted">{t.price ? rp(t.price) : t.estimate ? `perkiraan ${rp(t.estimate)}` : 'belum dicek'}</span></span>
        </button>
      {:else}
        <p class="empty muted t-body-s">Tidak ada perangkat di tahap ini{search ? ' yang cocok' : ''}.</p>
      {/each}
    </section>
  {/each}
</div>

{#if sel}
  <Sheet title={sel.device} subtitle="Nomor servis S-{String(sel.id).padStart(4, '0')} · masuk {days(sel.inDays)} lalu" onclose={() => (selId = null)}>
    <div class="status"><span class="badge {tone[sel.stage]}">{label[sel.stage]}</span><span class="muted t-body-s">{days(sel.age)} di tahap ini</span></div>
    <dl class="facts">
      <div class="wide"><dt>Keluhan</dt><dd>{sel.complaint}</dd></div>
      <div><dt>Pelanggan</dt><dd>{sel.customer}</dd></div>
      <div><dt>Nomor HP</dt><dd>{sel.phone}</dd></div>
      <div><dt>Teknisi</dt><dd>{sel.tech || 'belum ditentukan'}</dd></div>
      <div><dt>{sel.price ? 'Harga disepakati' : 'Perkiraan biaya'}</dt><dd>{sel.price ? rp(sel.price) : sel.estimate ? rp(sel.estimate) : '—'}</dd></div>
    </dl>
    <a class="btn tonal call" href="tel:{sel.phone}"><Icon name="phone" />Telepon {sel.customer}</a>
    {#if sel.parts.length}
      <h3 class="section-title">Suku cadang ditahan</h3>
      <ul class="parts">{#each sel.parts as p}<li><span>{p.name}<small class="muted">{p.q} pcs</small></span><b>{rp(p.q * p.cost)}</b></li>{/each}</ul>
    {/if}
    <h3 class="section-title">Riwayat</h3>
    <ol class="tl">
      {#each [...sel.history].reverse() as h, i}<li class:now={i === 0}><span class="dot"></span><span>{label[h.k]}</span><span class="muted t-body-s">{h.day === 0 ? 'hari ini' : `${h.day} hari lalu`}</span></li>{/each}
    </ol>
    <p class="muted t-body-s note">Perubahan tahap dicatat di aplikasi kasir. Halaman ini hanya menampilkan.</p>
  </Sheet>
{/if}

<style>
  .summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); margin-bottom: var(--s4) }
  .summary div { padding: var(--s4) var(--s5); display: flex; flex-direction: column; gap: 2px; min-width: 0 }
  .summary div + div { border-left: 1px solid var(--outline-variant) }
  .summary span { font-size: 13px; color: var(--on-surface-variant) }
  .summary b { font-size: 20px; line-height: 28px; font-weight: 600 }
  .summary small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .summary small.tone-danger { color: var(--danger); font-weight: 500 }
  .toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: var(--s3); margin-bottom: var(--s4) }
  .search { flex: 0 1 360px }
  .board { display: grid; grid-template-columns: repeat(var(--n), minmax(0, 1fr)); gap: var(--s3); align-items: start }
  .lane { background: var(--sc); border-radius: var(--r-l); padding: var(--s3); display: grid; gap: var(--s2); min-width: 0 }
  :global([data-theme="gelap"]) .lane { background: var(--sc-lowest) }
  .lane header { display: flex; align-items: center; justify-content: space-between; padding: var(--s1) var(--s1) var(--s2) }
  .ticket { display: grid; gap: 4px; padding: var(--s3); text-align: left; cursor: pointer; border-radius: var(--r-m); transition: border-color var(--dur) var(--ease), box-shadow var(--dur) var(--ease); width: 100% }
  .ticket:hover { border-color: var(--outline) }
  .ticket[aria-current="true"] { border-color: var(--primary); box-shadow: inset 0 0 0 1px var(--primary) }
  .row { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--s2) }
  .row b { font-weight: 500; font-size: 14px; line-height: 20px }
  .foot { font-size: 13px; line-height: 18px; margin-top: 4px; padding-top: var(--s2); border-top: 1px solid var(--outline-variant) }
  .empty { padding: var(--s3) var(--s1) }
  .status { display: flex; align-items: center; gap: var(--s3); margin-bottom: var(--s4) }
  .call { margin-top: var(--s3); width: 100% }
  .parts li { display: flex; justify-content: space-between; align-items: center; padding: var(--s2) 0; border-bottom: 1px solid var(--outline-variant) }
  .parts span { display: flex; flex-direction: column } .parts small { font-size: 12px } .parts b { font-weight: 600 }
  .tl li { display: grid; grid-template-columns: 12px 1fr auto; gap: var(--s3); align-items: center; padding: 8px 0; position: relative }
  .tl li + li::before { content: ''; position: absolute; left: 5px; top: -10px; height: 20px; width: 2px; background: var(--outline-variant) }
  .tl .dot { width: 12px; height: 12px; border-radius: 50%; border: 2px solid var(--outline); background: var(--surface) }
  .tl .now .dot { background: var(--primary); border-color: var(--primary) } .tl .now span:nth-child(2) { font-weight: 600 }
  .note { margin-top: var(--s4) }
  @media (max-width: 1199px) {
    .board { grid-template-columns: repeat(2, minmax(0, 1fr)) }
    .summary { grid-template-columns: 1fr 1fr } .summary div:nth-child(3) { border-left: 0 } .summary div:nth-child(n+3) { border-top: 1px solid var(--outline-variant) }
  }
  @media (max-width: 599px) {
    .board { grid-template-columns: minmax(0, 1fr) }
    .summary div { padding: var(--s3) var(--s4) } .summary b { font-size: 17px; line-height: 24px }
    .search { flex-basis: 100% }
  }
</style>
