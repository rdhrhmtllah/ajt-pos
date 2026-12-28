<script>
  import { untrack } from 'svelte'
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import Status from './Status.svelte'
  import Kabar from './Kabar.svelte'
  import { get } from './api.js'
  import { rp, qtyUnit, when, dateFull, daysSince, stage, STAGES } from './fmt.js'
  let { version, now, id = '', q: query = {} } = $props()

  const open = STAGES.slice(0, 4)
  const ageTone = (a) => (a >= 7 ? 'danger' : a >= 3 ? 'warning' : '')
  let filter = $state(open.some((s) => s.key === query.t) ? query.t : '')
  let search = $state('')
  let data = $state(null)
  let error = $state('')
  async function load() {
    try { data = await get('servis'); error = '' } catch (e) { if (!data) error = e.message }
  }
  $effect(() => { void version; untrack(load) })

  const tickets = $derived((data?.tickets ?? []).map((t) => ({ ...t, age: daysSince(t.stage_changed_at ?? t.created_at, now) })))
  const list = $derived.by(() => {
    const n = search.trim().toLowerCase()
    return tickets.filter((t) => !n || `${t.customer} ${t.device} ${t.phone} ${t.number} ${t.temp_number}`.toLowerCase().includes(n))
  })
  // Papan hanya memuat perangkat yang masih di toko; servis yang sudah diambil dicari menurut nomor di server.
  let collected = $state([])
  $effect(() => {
    const q = search.trim()
    if (q.length < 3 || !/\d/.test(q)) { collected = []; return }
    const t = setTimeout(() => get(`cari-nomor?q=${encodeURIComponent(q)}`).then(
      (d) => { if (search.trim() === q) collected = d.tickets.filter((x) => x.stage === 'COLLECTED') },
      () => { if (search.trim() === q) collected = [] }), 250)
    return () => clearTimeout(t)
  })
  const lanes = $derived(open.filter((s) => !filter || s.key === filter).map((s) => ({ ...s, items: list.filter((t) => t.stage === s.key).toSorted((a, b) => b.age - a.age) })))
  const sumBy = (s) => tickets.filter((t) => t.stage === s).reduce((a, t) => a + (t.price ?? t.approved ?? t.estimate ?? 0), 0)
  const late = $derived(tickets.filter((t) => t.age >= 7).length)
  const days = (d) => (d === 0 ? 'hari ini' : `${d} hari`)
  const money = (t) => (t.price ? rp(t.price) : t.approved ? rp(t.approved) : t.estimate ? `perkiraan ${rp(t.estimate)}` : 'belum dicek')

  let selId = $state(id || null)
  let detail = $state(null)
  let detailError = $state('')
  $effect(() => {
    const want = selId; void version
    if (!want) { detail = null; return }
    untrack(() => get(`servis/${encodeURIComponent(want)}`).then((d) => { if (selId === want) { detail = d; detailError = '' } }, (e) => (detailError = e.message)))
  })
  const choose = (t) => { selId = t.id; detail = null; history.replaceState(null, '', `#servis/${encodeURIComponent(t.id)}`) }
  const close = () => { selId = null; history.replaceState(null, '', '#servis') }
  const sel = $derived(detail?.ticket ?? tickets.find((t) => t.id === selId) ?? collected.find((t) => t.id === selId))
</script>

{#if !data}
  <Status {error} onretry={load} />
{:else}
<section class="card summary" aria-label="Ringkasan servis">
  <div><span>Di toko</span><b>{tickets.length} perangkat</b><small class:tone-danger={late}>{late ? `${late} lewat 7 hari di tahapnya` : 'semua di bawah 7 hari'}</small><small>suku cadang ditahan {rp(data.reserved_value)}</small></div>
  <div><span>Siap diambil</span><b>{rp(sumBy('READY'))}</b><small>uang menunggu dijemput</small></div>
  <div><span>Menunggu persetujuan</span><b>{rp(sumBy('WAITING'))}</b><small>harga sudah disampaikan</small></div>
  <div><span>Diambil bulan ini</span><b>{rp(data.collected_month.income)}</b><small>{data.collected_month.count} perangkat</small></div>
</section>

<Kabar {version} {now} onopen={choose} onsent={load} />

<div class="toolbar">
  <div class="chips" role="group" aria-label="Tahap">
    <button class="chip" aria-pressed={filter === ''} onclick={() => (filter = '')}>{#if !filter}<Icon name="check" size={18} />{/if}Semua{' '}<span class="n">{tickets.length}</span></button>
    {#each open as s}<button class="chip" aria-pressed={filter === s.key} onclick={() => (filter = filter === s.key ? '' : s.key)}>{#if filter === s.key}<Icon name="check" size={18} />{/if}{s.label}{' '}<span class="n">{tickets.filter((t) => t.stage === s.key).length}</span></button>{/each}
  </div>
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari pelanggan, perangkat, nomor HP, nomor servis" bind:value={search} /></label>
</div>

{#if collected.length}
  <section class="card card-pad found" aria-label="Servis yang sudah diambil">
    <h2 class="section-title">Sudah diambil</h2>
    {#each collected as t (t.id)}
      <button class="ticket card" aria-current={selId === t.id} onclick={() => choose(t)}>
        <span class="row"><b>{t.device || 'Perangkat'}</b><span class="muted t-body-s">{t.number}{t.temp_number ? ` (${t.temp_number})` : ''}</span></span>
        <span class="row foot"><span>{t.customer}</span><span class="muted">{money(t)}</span></span>
      </button>
    {/each}
  </section>
{/if}

<div class="board" class:one={lanes.length === 1} style="--n:{lanes.length}">
  {#each lanes as l (l.key)}
    <section class="lane" aria-labelledby="lane-{l.key}">
      <header><span class="badge {l.tone}">{l.label}</span><span class="muted t-body-s" id="lane-{l.key}">{l.items.length} perangkat</span></header>
      {#each l.items as t (t.id)}
        <button class="ticket card" aria-current={selId === t.id} onclick={() => choose(t)}>
          <span class="row"><b>{t.device || 'Perangkat'}</b>{#if t.age >= 3}<span class="badge {ageTone(t.age)}"><Icon name="clock" size={14} />{t.age} hari</span>{/if}</span>
          {#if t.complaint}<span class="muted t-body-s">{t.complaint}</span>{/if}
          <span class="muted t-body-s">{t.number}{t.temp_number ? ` (${t.temp_number})` : ''}</span>
          <span class="row foot"><span>{t.customer}</span><span class="muted">{money(t)}</span></span>
        </button>
      {:else}
        <p class="empty muted t-body-s">Tidak ada perangkat di tahap ini{search ? ' yang cocok' : ''}.</p>
      {/each}
    </section>
  {/each}
</div>
{/if}

{#if selId && (sel || detailError)}
  <Sheet title={sel?.device || 'Tiket servis'} subtitle={sel ? `Masuk ${dateFull(sel.created_at)}, ${days(daysSince(sel.created_at, now))}${daysSince(sel.created_at, now) ? ' lalu' : ''}` : ''} onclose={close}>
    {#if !sel}<p class="muted">{detailError}</p>
    {:else}
      {@const st = stage(sel.stage)}
      <div class="status"><span class="badge {st.tone}">{st.label}</span>{#if sel.stage !== 'COLLECTED'}<span class="muted t-body-s">{days(daysSince(sel.stage_changed_at ?? sel.created_at, now))} di tahap ini</span>{:else if sel.picked_at}<span class="muted t-body-s">diambil {when(sel.picked_at, now)}</span>{/if}</div>
      <dl class="facts">
        <div><dt>No. servis</dt><dd>{sel.number}{sel.temp_number ? ` (sementara ${sel.temp_number})` : ''}</dd></div>
        <div class="wide"><dt>Keluhan</dt><dd>{sel.complaint || '—'}</dd></div>
        <div><dt>Pelanggan</dt><dd>{sel.customer || '—'}</dd></div>
        <div><dt>Nomor HP</dt><dd>{sel.phone || '—'}</dd></div>
        {#if sel.address}<div class="wide"><dt>Alamat</dt><dd>{sel.address}</dd></div>{/if}
        <div><dt>Teknisi</dt><dd>{sel.technician || 'belum ditentukan'}</dd></div>
        {#if sel.warranty_of}<div><dt>Klaim garansi dari</dt><dd>{sel.warranty_of}</dd></div>{/if}
        {#if sel.dp}<div><dt>DP</dt><dd>{rp(sel.dp)}</dd></div>{/if}
        {#if sel.refunded}<div><dt>Uang dikembalikan</dt><dd>−{rp(sel.refunded)}</dd></div>{/if}
        <div><dt>{sel.price ? 'Harga' : sel.approved ? 'Disetujui' : 'Perkiraan biaya'}</dt><dd>{sel.price ? rp(sel.price) : sel.approved ? rp(sel.approved) : sel.estimate ? rp(sel.estimate) : '—'}</dd></div>
      </dl>
      {#if sel.phone}<a class="btn tonal call" href="tel:{sel.phone.replace(/[^\d+]/g, '')}"><Icon name="phone" />Telepon {sel.customer}</a>{/if}
      {#if detail?.parts.length}
        <h3 class="section-title">Suku cadang {sel.stage === 'COLLECTED' ? 'dipakai' : 'ditahan'}</h3>
        <ul class="parts">{#each detail.parts as p}<li><a href="#stok/{encodeURIComponent(p.product_id)}">{p.name}<small class="muted">{qtyUnit(p.consumed ?? p.quantity, p.unit)}</small></a>{#if p.unit_cost}<b>{rp(((p.consumed ?? p.quantity) * p.unit_cost) / 100)}</b>{/if}</li>{/each}</ul>
      {/if}
      <h3 class="section-title">Riwayat</h3>
      {#if !detail}<p class="muted t-body-s">Memuat…</p>
      {:else}
        <ol class="tl">
          {#each detail.history as h, i}<li class:now={i === 0}><span class="dot"></span><span class="tx"><span>{h.description}</span><small class="muted">{when(h.created_at, now)}{h.operator ? ` · ${h.operator}` : ''}</small></span></li>
          {:else}<li><span class="dot"></span><span class="tx"><span>Diterima</span><small class="muted">{when(sel.created_at, now)}</small></span></li>{/each}
        </ol>
      {/if}
      <p class="muted t-body-s note">Perubahan tahap dicatat di aplikasi kasir. Halaman ini hanya menampilkan.</p>
    {/if}
  </Sheet>
{/if}

<style>
  .found { display: grid; gap: var(--s3); margin-bottom: var(--s4) }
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
  .board.one { grid-template-columns: minmax(0, 1fr) !important }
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
  .parts a { display: flex; flex-direction: column; justify-content: center; min-height: 44px; flex: 1; color: var(--on-surface) } .parts a:hover { color: var(--primary) } .parts small { font-size: 12px } .parts b { font-weight: 600 }
  .tl li { display: grid; grid-template-columns: 12px 1fr; gap: var(--s3); align-items: start; padding: 8px 0; position: relative }
  .tl li + li::before { content: ''; position: absolute; left: 5px; top: -14px; height: 22px; width: 2px; background: var(--outline-variant) }
  .tl .dot { width: 12px; height: 12px; border-radius: 50%; border: 2px solid var(--outline); background: var(--surface); margin-top: 4px }
  .tl .now .dot { background: var(--primary); border-color: var(--primary) } .tl .now .tx > span { font-weight: 600 }
  .tx { display: flex; flex-direction: column } .tx small { font-size: 12px; line-height: 16px }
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
