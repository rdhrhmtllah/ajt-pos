<script>
  import { untrack } from 'svelte'
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import Status from './Status.svelte'
  import { get } from './api.js'
  import { rp, dateFull, stage } from './fmt.js'
  let { version, now, id = '' } = $props()

  let data = $state(null)
  let error = $state('')
  async function load() {
    try { data = await get('pelanggan'); error = '' } catch (e) { if (!data) error = e.message }
  }
  $effect(() => { void version; untrack(load) })

  const rows = $derived((data?.customers ?? []).map((c) => ({ ...c, active: c.visits.find((v) => v.stage !== 'COLLECTED'), last: c.visits[0]?.at ?? 0 })))
  let search = $state('')
  let filter = $state('')
  let sort = $state('last')
  let selKey = $state(id || null)
  const sel = $derived(rows.find((c) => c.key === selKey))
  const list = $derived.by(() => {
    const n = search.trim().toLowerCase()
    const l = rows.filter((c) => (!n || `${c.name} ${c.phone} ${c.address}`.toLowerCase().includes(n)) && (!filter || (filter === 'aktif' ? c.active : c.visits.length >= 3)))
    return l.toSorted(sort === 'visits' ? (a, b) => b.visits.length - a.visits.length : sort === 'spent' ? (a, b) => b.spent - a.spent : (a, b) => b.last - a.last)
  })
  const repeat = $derived(rows.filter((c) => c.visits.length >= 2).length)
  const choose = (c) => { selKey = c.key; history.replaceState(null, '', `#pelanggan/${encodeURIComponent(c.key)}`) }
  const close = () => { selKey = null; history.replaceState(null, '', '#pelanggan') }
</script>

<p class="lead muted">Data pelanggan berasal dari tiket servis. Penjualan di kasir tidak mencatat nama pembeli.</p>

<div class="toolbar">
  <div class="chips" role="group" aria-label="Saring">
    {#each [['', 'Semua', rows.length], ['aktif', 'Sedang servis', rows.filter((c) => c.active).length], ['setia', 'Datang 3 kali atau lebih', rows.filter((c) => c.visits.length >= 3).length]] as [k, l, n]}
      <button class="chip" aria-pressed={filter === k} onclick={() => (filter = k)}>{#if filter === k}<Icon name="check" size={18} />{/if}{l}{' '}<span class="n">{n}</span></button>
    {/each}
  </div>
  <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari nama, nomor HP, alamat" bind:value={search} /></label>
  <label class="field sel"><select bind:value={sort} aria-label="Urutan"><option value="last">Kunjungan terakhir</option><option value="visits">Paling sering datang</option><option value="spent">Biaya servis terbesar</option></select></label>
</div>

{#if !data}
  <Status {error} onretry={load} />
{:else}
{#if rows.length}<p class="muted t-body-s stat">{rows.length} pelanggan · {repeat} datang lebih dari sekali ({Math.round((repeat / rows.length) * 100)}%)</p>{/if}
<section class="card dl cust" aria-label="Daftar pelanggan">
  <div class="dl-head"><span>Nama</span><span>Nomor HP</span><span>Servis terakhir</span><span>Status</span><span class="r">Kunjungan</span><span class="r">Total dibayar</span></div>
  {#each list as c (c.key)}
    <button class="dl-row" aria-current={selKey === c.key} onclick={() => choose(c)}>
      <span class="m-main"><span class="strong">{c.name || 'Tanpa nama'}</span><small>{c.address || '—'}</small></span>
      <span class="muted">{c.phone || '—'}</span>
      <span class="m-sub">{c.visits[0]?.device}<small class="hide-m">{dateFull(c.last)}</small><span class="m-only">{' · '}{dateFull(c.last)}</span></span>
      <span>{#if c.active}<span class="badge {stage(c.active.stage).tone}">{stage(c.active.stage).label}</span>{:else}<span class="muted">—</span>{/if}</span>
      <span class="r m-num2">{c.visits.length}<span class="m-only">{' kunjungan'}</span></span>
      <span class="r m-num strong">{c.spent ? rp(c.spent) : '—'}</span>
    </button>
  {:else}
    <div class="dl-empty">
      {#if rows.length}<b>Tidak ada pelanggan yang cocok</b>Coba nama atau nomor HP lain.
      {:else}<b>Belum ada pelanggan</b>Pelanggan muncul dari tiket servis yang dicatat di HP kasir.{/if}
    </div>
  {/each}
</section>
{/if}

{#if sel}
  <Sheet title={sel.name || 'Tanpa nama'} subtitle={sel.address} onclose={close}>
    <dl class="facts">
      <div><dt>Nomor HP</dt><dd>{sel.phone || '—'}</dd></div>
      <div><dt>Kunjungan</dt><dd>{sel.visits.length} kali</dd></div>
      <div><dt>Total dibayar</dt><dd>{rp(sel.spent)}</dd></div>
      <div><dt>Pertama datang</dt><dd>{dateFull(sel.visits.at(-1).at)}</dd></div>
    </dl>
    {#if sel.phone}<a class="btn tonal call" href="tel:{sel.phone.replace(/[^\d+]/g, '')}"><Icon name="phone" />Telepon {sel.name}</a>{/if}
    <h3 class="section-title">Riwayat servis</h3>
    <ul class="visits">
      {#each sel.visits as v}
        <li><a href="#servis/{encodeURIComponent(v.id)}"><span class="strong">{v.device}</span><small class="muted">{dateFull(v.at)}</small></a>
          <span class="r">{#if v.stage === 'COLLECTED'}<b>{v.price ? rp(v.price) : '—'}</b>{:else}<span class="badge {stage(v.stage).tone}">{stage(v.stage).label}</span>{/if}</span></li>
      {/each}
    </ul>
  </Sheet>
{/if}

<style>
  .lead { margin-bottom: var(--s4); max-width: 70ch }
  .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: var(--s3); margin-bottom: var(--s3) }
  .chips { flex: 1 1 100% }
  .search { flex: 1 1 260px; max-width: 420px } .sel { width: 220px }
  .stat { margin-bottom: var(--s2) }
  .cust { --cols: minmax(0, 1.2fr) 140px minmax(0, 1.3fr) 170px 88px 120px }
  .strong { font-weight: 500 }
  .call { margin-top: var(--s3); width: 100% }
  .visits li { display: flex; justify-content: space-between; align-items: center; gap: var(--s3); padding: 10px 0; border-bottom: 1px solid var(--outline-variant) }
  .visits a { display: flex; flex-direction: column; color: var(--on-surface) } .visits a:hover .strong { color: var(--primary) }
  .visits small { font-size: 12px } .visits b { font-weight: 600 }
  @media (max-width: 1199px) {
    .cust { --cols: minmax(0, 1.2fr) minmax(0, 1.2fr) 170px 120px }
    .cust :global(.dl-head > :nth-child(2)), .cust :global(.dl-row > :nth-child(2)), .cust :global(.dl-head > :nth-child(5)), .cust :global(.dl-row > :nth-child(5)) { display: none }
  }
  @media (max-width: 599px) { .search { flex-basis: 100%; max-width: none } .sel { flex: 1; width: auto } .hide-m { display: none } }
</style>
