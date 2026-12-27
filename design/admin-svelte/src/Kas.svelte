<script>
  // Laci uang toko: hari tertutup sendiri lewat tengah malam; yang uangnya belum dihitung ditandai, selisih memakai nama petugas.
  import Status from './Status.svelte'
  import { get } from './api.js'
  import { rp, when, dayLabel, isoToMs } from './fmt.js'
  let { version, now } = $props()

  let data = $state(null)
  let error = $state('')
  const load = async () => {
    try { data = await get('kas'); error = '' } catch (e) { if (!data) error = e.message }
  }
  $effect(() => { void version; load() })

  const KIND = { MASUK: 'Uang masuk', KELUAR: 'Uang keluar', SETOR: 'Setoran ke pemilik', DP: 'DP servis', DP_KEMBALI: 'DP dikembalikan', RETUR: 'Retur barang', RETUR_SERVIS: 'Uang servis dikembalikan', BATAL: 'Nota dibatalkan' }
  const STATUS = { dihitung: ['Sudah dihitung', 'success'], berjalan: ['Berjalan', ''], belum: ['Belum dihitung', 'warning'], tanpa_tunai: ['Tanpa uang tunai', ''], sebelum_mulai: ['Sebelum pencatatan', ''] }
  const diff = (n) => (n < 0 ? `kurang ${rp(-n)}` : n > 0 ? `lebih ${rp(n)}` : 'pas')
  const days = $derived(data?.days ?? [])
  const waiting = $derived(days.filter((d) => d.status === 'belum').length)
  const month = $derived(days.reduce((a, d) => a + d.difference, 0))
  let kind = $state('')
  const entries = $derived((data?.entries ?? []).filter((e) => !kind || e.kind === kind))
  const link = (e) => (!e.ref ? undefined : e.kind === 'RETUR' || e.kind === 'BATAL' ? `#transaksi/${encodeURIComponent(e.ref)}` : e.kind.includes('DP') || e.kind === 'RETUR_SERVIS' ? `#servis/${encodeURIComponent(e.ref)}` : undefined)
</script>

{#if !data}<Status {error} onretry={load} />
{:else}
<section class="card summary" aria-label="Keadaan laci">
  <div><span>Seharusnya di laci</span><b>{data.last_count ? rp(data.expected) : '—'}</b><small>{data.last_count ? 'menurut sistem, uang tunai saja' : 'hitung laci sekali di HP untuk memulai'}</small></div>
  <div><span>Hitungan terakhir</span><b>{data.last_count ? rp(data.last_count.counted) : '—'}</b><small>{data.last_count ? `${when(data.last_count.at, now)} · ${data.last_count.operator}` : 'belum pernah dihitung'}</small></div>
  <div><span>Belum dihitung</span><b>{waiting} hari</b><small>dalam 30 hari terakhir</small></div>
  <div><span>Jumlah selisih</span><b class:bad={month < 0}>{month ? diff(month) : 'pas'}</b><small>dalam 30 hari terakhir</small></div>
</section>

<section class="card dl days" aria-labelledby="h-hari">
  <div class="card-head pad"><h2 id="h-hari">Tutup kas per hari</h2><span class="muted t-body-s">hari tertutup otomatis lewat tengah malam</span></div>
  <div class="dl-head"><span>Hari</span><span class="r">Tunai masuk</span><span class="r">Tunai keluar</span><span class="r">Seharusnya</span><span class="r">Non-tunai</span><span>Hitungan laci</span></div>
  {#each days as d (d.day)}
    {@const other = Object.entries(d.methods).filter(([k]) => k !== 'Tunai')}
    <div class="dl-row">
      <span class="m-main strong"><span class="day">{dayLabel(isoToMs(d.day), now)}</span> <span class="badge {STATUS[d.status][1]} tag">{STATUS[d.status][0]}</span></span>
      <span class="r hide-m">{rp(d.in)}</span>
      <span class="r hide-m">{d.out ? `−${rp(d.out)}` : '—'}</span>
      <span class="r m-num strong">{d.status === 'sebelum_mulai' ? '—' : rp(d.closing)}</span>
      <span class="r hide-m">{#each other as [k, v]}<small>{k} {rp(v)}</small>{:else}—{/each}</span>
      <span class="m-sub">
        <span class="m-only">masuk {rp(d.in)}{d.out ? `, keluar ${rp(d.out)}` : ''}{other.map(([k, v]) => `, ${k} ${rp(v)}`).join('')}</span>
        {#each d.counts as c}<small class="count">{rp(c.counted)} · {c.difference === null ? 'modal awal' : ''}{#if c.difference !== null}<b class:bad={c.difference < 0} class:more={c.difference > 0}>{diff(c.difference)}</b>{/if} · {c.operator}, {when(c.at, now)}{c.note ? ` · ${c.note}` : ''}</small>{:else}<small class="hide-m">—</small>{/each}
      </span>
    </div>
  {:else}<div class="dl-empty"><b>Belum ada uang tunai yang bergerak</b>Data muncul setelah ada penjualan tunai atau hitungan laci dari HP.</div>{/each}
</section>

<section class="card dl moves" aria-labelledby="h-gerak">
  <div class="card-head pad"><h2 id="h-gerak">Uang di luar penjualan</h2>
    <label class="field sel"><select bind:value={kind} aria-label="Jenis"><option value="">Semua jenis</option>{#each Object.entries(KIND) as [k, l]}<option value={k}>{l}</option>{/each}</select></label></div>
  <div class="dl-head"><span>Waktu</span><span>Keterangan</span><span class="r">Jumlah</span></div>
  {#each entries as e}
    <a class="dl-row" href={link(e)}>
      <span class="muted m-sub">{when(e.at, now)}</span>
      <span class="m-main"><span class="strong">{KIND[e.kind] ?? e.kind}{e.number ? ` · ${e.number}` : ''}</span><small>{[e.note, e.operator, e.method].filter(Boolean).join(' · ')}</small></span>
      <span class="r m-num strong" class:bad={e.amount < 0}>{e.amount > 0 ? '+' : ''}{rp(e.amount)}</span>
    </a>
  {:else}<div class="dl-empty">Belum ada catatan.</div>{/each}
</section>
{/if}

<style>
  .summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); margin-bottom: var(--s4) }
  .summary div { padding: var(--s4) var(--s5); display: flex; flex-direction: column; gap: 2px }
  .summary div + div { border-left: 1px solid var(--outline-variant) }
  .summary span { font-size: 13px; color: var(--on-surface-variant) }
  .summary b { font-size: 20px; line-height: 28px; font-weight: 600 }
  .summary small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .days { --cols: minmax(0, 1.3fr) 110px 110px 120px 130px minmax(0, 2fr); margin-bottom: var(--s4) }
  .moves { --cols: 160px minmax(0, 1fr) 140px }
  .pad { padding: var(--s4) var(--s5) var(--s2); margin: 0 }
  .sel { width: 200px }
  .tag { height: 20px; white-space: nowrap }
  .strong { font-weight: 500 }
  .day { margin-right: var(--s1) }
  .days small { display: block; font-size: 12px; line-height: 18px }
  .count b { font-weight: 600 }
  .bad { color: var(--danger) } .more { color: var(--success) }
  a.dl-row { color: var(--on-surface) }
  @media (max-width: 839px) { .summary { grid-template-columns: 1fr 1fr } .summary div:nth-child(3) { border-left: 0 } .summary div:nth-child(n+3) { border-top: 1px solid var(--outline-variant) } .hide-m { display: none } .days .hide-m { display: none } }
  @media (max-width: 599px) { .summary div { padding: var(--s3) var(--s4) } .summary b { font-size: 17px; line-height: 24px } }
</style>
