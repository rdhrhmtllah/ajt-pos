<script>
  import { untrack, onMount } from 'svelte'
  import Icon from './Icon.svelte'
  import Status from './Status.svelte'
  import { get, post } from './api.js'
  import { when, dateFull, ago, hhmm, dayLabel } from './fmt.js'
  let { version, now, tab = '', user, store, onchange } = $props()

  const TABS = [['perangkat', 'Perangkat'], ['pengguna', 'Pengguna'], ['log', 'Log'], ['toko', 'Toko']]
  const active = $derived(TABS.some((t) => t[0] === tab) ? tab : 'perangkat')

  // ---- perangkat ----
  let dev = $state(null)
  let devError = $state('')
  const loadDev = async () => { try { dev = await get('perangkat'); devError = '' } catch (e) { if (!dev) devError = e.message } }
  let code = $state(null) // { code, expires }
  let codeError = $state('')
  let busy = $state('')
  let confirmId = $state('')
  let tick = $state(Date.now())
  onMount(() => { const t = setInterval(() => (tick = Date.now()), 1000); return () => clearInterval(t) })
  const left = $derived(code ? Math.max(0, Math.floor((code.expires - tick) / 1000)) : 0)
  $effect(() => { if (code && left === 0) code = null })
  async function newCode() {
    busy = 'kode'; codeError = ''
    try { const r = await post('perangkat/kode'); code = { code: r.code, expires: Date.now() + (r.expires_at - r.now) } }
    catch (e) { codeError = e.message } finally { busy = '' }
  }
  async function revoke(id) {
    busy = id
    try { await post(`perangkat/${encodeURIComponent(id)}/cabut`); confirmId = ''; await loadDev(); onchange?.() }
    catch (e) { devError = e.message } finally { busy = '' }
  }
  let copied = $state(false)
  async function copyServer() { try { await navigator.clipboard.writeText(dev.server); copied = true; setTimeout(() => (copied = false), 2000) } catch { /* tidak tersedia */ } }

  // ---- pengguna ----
  let users = $state(null)
  let userError = $state('')
  const loadUsers = async () => { try { users = await get('pengguna'); userError = '' } catch (e) { if (!users) userError = e.message } }
  let form = $state({ nama: '', sandi: '', ulang: '' })
  let formMsg = $state({ ok: '', err: '' })
  async function saveUser(e) {
    e.preventDefault(); formMsg = { ok: '', err: '' }
    if (!form.nama.trim()) { formMsg.err = 'Isi nama pengguna.'; return }
    if (form.sandi.length < 10) { formMsg.err = 'Sandi minimal 10 karakter.'; return }
    if (form.sandi !== form.ulang) { formMsg.err = 'Ulangi sandi tidak sama.'; return }
    busy = 'user'
    try { const r = await post('pengguna', { ...form, nama: form.nama.trim() }); formMsg.ok = r.message; form = { nama: '', sandi: '', ulang: '' }; await loadUsers() }
    catch (err) { formMsg.err = err.message } finally { busy = '' }
  }

  // ---- log ----
  let log = $state(null)
  let logError = $state('')
  let search = $state('')
  let page = $state(1)
  let kind = $state('')
  async function loadLog(reset = true) {
    const p = reset ? 1 : page + 1
    try {
      const r = await get(`log?hal=${p}&q=${encodeURIComponent(search.trim())}`)
      log = reset || !log ? r : { ...r, events: [...log.events, ...r.events] }
      page = p; logError = ''
    } catch (e) { if (!log) logError = e.message }
  }
  let searchTimer
  const onSearch = () => { clearTimeout(searchTimer); searchTimer = setTimeout(() => loadLog(true), 300) }
  const KINDS = { jual: ['Penjualan', 'info'], servis: ['Servis', 'received'], stok: ['Stok', 'warning'], batal: ['Pembatalan', 'danger'], akun: ['Akun', ''] }
  const classify = (d) => {
    const s = d.toLowerCase()
    if (/(membatalkan|dibatalkan|batal)/.test(s)) return 'batal'
    if (/(pin|masuk sebagai|kode pemulihan|petugas)/.test(s)) return 'akun'
    if (/(servis|tahap|menyerahkan|teknisi|perangkat)/.test(s)) return 'servis'
    if (/(stok|barang masuk|harga|koreksi|opname|produk)/.test(s)) return 'stok'
    return 'jual'
  }
  const events = $derived((log?.events ?? []).map((e) => ({ ...e, kind: classify(e.description) })).filter((e) => !kind || e.kind === kind))

  $effect(() => {
    const a = active; void version
    untrack(() => { if (a === 'perangkat') loadDev(); else if (a === 'pengguna') loadUsers(); else if (a === 'log') loadLog(true) })
  })
</script>

<div class="tabs" role="tablist" aria-label="Bagian pengaturan">
  {#each TABS as [k, l]}<a role="tab" href="#pengaturan/{k}" aria-selected={active === k}>{l}</a>{/each}
</div>

{#if active === 'perangkat'}
  {#if !dev}<Status error={devError} onretry={loadDev} rows={3} />
  {:else}
  <div class="two">
    <section class="card card-pad" aria-labelledby="h-dev">
      <div class="card-head"><h2 id="h-dev">HP kasir</h2><span class="muted t-body-s">{dev.devices.filter((d) => !d.revoked_at).length} aktif</span></div>
      {#if devError}<p class="msg err">{devError}</p>{/if}
      <ul class="devs">
        {#each dev.devices as d (d.id)}
          <li class:off={d.revoked_at}>
            <span class="ic"><Icon name="sync" size={20} /></span>
            <span class="tx"><b>{d.name || 'HP kasir'}</b><small>dipasangkan {dateFull(d.created_at)}</small>
              <small>{d.revoked_at ? `dicabut ${when(d.revoked_at, now)}` : d.last_sync_at ? `kiriman terakhir ${ago(d.last_sync_at, now)}` : 'belum mengirim data'}</small></span>
            {#if d.revoked_at}<span class="badge">Dicabut</span>
            {:else if confirmId === d.id}
              <span class="confirm"><button class="btn text" onclick={() => (confirmId = '')}>Batal</button><button class="btn danger" disabled={busy === d.id} onclick={() => revoke(d.id)}>Cabut akses</button></span>
            {:else}<span class="badge success">Aktif</span><button class="btn text" onclick={() => (confirmId = d.id)}>Cabut</button>{/if}
          </li>
        {:else}
          <li class="none muted">Belum ada HP kasir yang terhubung. Ikuti langkah Hubungkan HP kasir.</li>
        {/each}
      </ul>
      {#if dev.devices.length}<p class="muted t-body-s">Mencabut perangkat menghentikan kirimannya. Data yang sudah masuk tetap tersimpan.</p>{/if}
    </section>

    <section class="card card-pad pair" aria-labelledby="h-pair">
      <div class="card-head"><h2 id="h-pair">Hubungkan HP kasir</h2></div>
      <ol class="steps">
        <li>Di HP kasir, buka tab Setelan, tekan Buka mode pemilik, lalu cari bagian Server pusat.</li>
        <li>Isi alamat server: <button class="addr" onclick={copyServer} title="Salin alamat">{dev.server}<Icon name={copied ? 'check' : 'copy'} size={16} /></button></li>
        <li>Buat kode pairing di bawah, isi di kolom Kode pairing, lalu tekan Hubungkan. Kode berlaku 10 menit dan hanya bisa dipakai sekali.</li>
      </ol>
      {#if code}
        <div class="code" aria-live="polite"><b>{code.code}</b><span>berlaku {Math.floor(left / 60)}:{String(left % 60).padStart(2, '0')} lagi</span></div>
        <button class="btn text" onclick={newCode} disabled={busy === 'kode'}>Buat kode baru</button>
      {:else}
        <button class="btn filled" onclick={newCode} disabled={busy === 'kode'}>{busy === 'kode' ? 'Membuat…' : 'Buat kode pairing'}</button>
      {/if}
      {#if codeError}<p class="msg err">{codeError}</p>{/if}
    </section>
  </div>
  {/if}
{:else if active === 'pengguna'}
  {#if !users}<Status error={userError} onretry={loadUsers} rows={3} />
  {:else}
  <div class="two">
    <section class="card dl ulist" aria-label="Pengguna web">
      <div class="dl-head"><span>Nama pengguna</span><span>Dibuat</span><span class="r">Sesi aktif</span></div>
      {#each users.users as u}
        <div class="dl-row">
          <span class="m-main"><span class="strong">{u.name}</span>{#if u.name === users.me}<small>akun Anda</small>{/if}</span>
          <span class="m-sub">{dateFull(u.created_at)}</span>
          <span class="r m-num">{u.sessions}</span>
        </div>
      {/each}
    </section>
    <form class="card card-pad" onsubmit={saveUser} novalidate aria-labelledby="h-user">
      <div class="card-head"><h2 id="h-user">Tambah pengguna atau ganti sandi</h2></div>
      <p class="muted t-body-s hint">Isi nama yang sudah ada untuk mengganti sandinya.</p>
      <label class="lbl" for="u-n">Nama pengguna</label>
      <div class="field"><input id="u-n" autocomplete="off" autocapitalize="none" bind:value={form.nama} placeholder={user} /></div>
      <label class="lbl" for="u-p">Sandi baru (minimal 10 karakter)</label>
      <div class="field"><input id="u-p" type="password" autocomplete="new-password" bind:value={form.sandi} /></div>
      <label class="lbl" for="u-r">Ulangi sandi</label>
      <div class="field"><input id="u-r" type="password" autocomplete="new-password" bind:value={form.ulang} /></div>
      {#if formMsg.err}<p class="msg err" role="alert">{formMsg.err}</p>{/if}
      {#if formMsg.ok}<p class="msg ok" role="status">{formMsg.ok}</p>{/if}
      <button class="btn filled" type="submit" disabled={busy === 'user'}>{busy === 'user' ? 'Menyimpan…' : 'Simpan'}</button>
    </form>
  </div>
  {#if users.users.some((u) => u.name.toLowerCase() === 'admin')}
    <p class="warn"><Icon name="warning" size={20} /><span>Akun <b>admin</b> dibuat untuk uji. Ganti sandinya sebelum web admin dipakai toko.</span></p>
  {/if}
  {/if}
{:else if active === 'log'}
  <div class="toolbar">
    <label class="field search"><Icon name="search" /><input type="search" placeholder="Cari aktivitas atau nama petugas" bind:value={search} oninput={onSearch} /></label>
  </div>
  <div class="chips log-chips" role="group" aria-label="Jenis aktivitas">
    <button class="chip" aria-pressed={!kind} onclick={() => (kind = '')}>{#if !kind}<Icon name="check" size={18} />{/if}Semua</button>
    {#each Object.entries(KINDS) as [k, [l]]}<button class="chip" aria-pressed={kind === k} onclick={() => (kind = kind === k ? '' : k)}>{#if kind === k}<Icon name="check" size={18} />{/if}{l}</button>{/each}
  </div>
  {#if !log}<Status error={logError} onretry={() => loadLog(true)} />
  {:else}
  <section class="card dl lg" aria-label="Log aktivitas">
    <div class="dl-head"><span>Waktu</span><span>Petugas</span><span>Aktivitas</span><span class="r">Jenis</span></div>
    {#each events as e, i (i)}
      <div class="dl-row"><span class="muted m-num2">{dayLabel(e.created_at, now) === 'Hari ini' ? hhmm(e.created_at) : when(e.created_at, now)}</span><span class="strong m-sub">{e.operator || '—'}</span><span class="m-main">{e.description}</span><span class="r m-num"><span class="badge {KINDS[e.kind][1]}">{KINDS[e.kind][0]}</span></span></div>
    {:else}
      <div class="dl-empty"><b>Tidak ada aktivitas yang cocok</b>Ubah pencarian atau jenis aktivitas.</div>
    {/each}
  </section>
  {#if log.more}<button class="btn outlined more" onclick={() => loadLog(false)}>Muat lebih banyak</button>{/if}
  {/if}
{:else}
  <section class="card card-pad toko" aria-labelledby="h-toko">
    <div class="card-head"><h2 id="h-toko">Data toko</h2><span class="muted t-body-s">diatur di aplikasi kasir</span></div>
    <dl class="facts">
      <div><dt>Nama toko</dt><dd>{store.name}</dd></div>
      <div><dt>Telepon</dt><dd>{store.phone || '—'}</dd></div>
      <div class="wide"><dt>Alamat</dt><dd>{store.address || '—'}</dd></div>
      <div class="wide"><dt>Catatan di struk</dt><dd>{store.footer || '—'}</dd></div>
      <div class="wide"><dt>Zona waktu</dt><dd>WIB (UTC+7)</dd></div>
    </dl>
  </section>
{/if}

<style>
  .tabs { display: flex; gap: var(--s1); border-bottom: 1px solid var(--outline-variant); margin-bottom: var(--s5); overflow-x: auto; scrollbar-width: none }
  .tabs a { position: relative; height: 48px; padding: 0 var(--s4); display: inline-flex; align-items: center; color: var(--on-surface-variant); font-weight: 500; white-space: nowrap; border-radius: var(--r-xs) var(--r-xs) 0 0; transition: background var(--dur) var(--ease) }
  .tabs a:hover { background: color-mix(in srgb, var(--on-surface) 6%, transparent) }
  .tabs a[aria-selected="true"] { color: var(--primary) }
  .tabs a[aria-selected="true"]::after { content: ''; position: absolute; left: var(--s4); right: var(--s4); bottom: 0; height: 3px; border-radius: 3px 3px 0 0; background: var(--primary) }
  .two { display: grid; grid-template-columns: minmax(0, 3fr) minmax(320px, 2fr); gap: var(--s4); align-items: start }
  .devs li { display: flex; align-items: center; gap: var(--s3); padding: var(--s3) 0; border-bottom: 1px solid var(--outline-variant); flex-wrap: wrap }
  .devs li:last-child { border-bottom: 0; margin-bottom: var(--s2) }
  .devs li.off { opacity: .7 } .devs li.none { display: block }
  .ic { width: 40px; height: 40px; border-radius: var(--r-s); background: var(--secondary-container); color: var(--on-secondary-container); display: grid; place-items: center; flex: none }
  .tx { flex: 1; display: flex; flex-direction: column; min-width: 160px } .tx b { font-weight: 500 } .tx small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .confirm { display: flex; gap: var(--s1) }
  .steps { list-style: decimal; padding-left: 20px; margin-bottom: var(--s4); display: grid; gap: 8px; color: var(--on-surface-variant) }
  .addr { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--outline-variant); background: var(--sc-low); border-radius: var(--r-xs); padding: 6px var(--s2); min-height: 36px; font: inherit; font-size: 13px; color: var(--on-surface); cursor: pointer; word-break: break-all; text-align: left }
  .code { display: flex; flex-direction: column; align-items: center; gap: 4px; padding: var(--s4); border-radius: var(--r-m); background: var(--primary-container); color: var(--on-primary-container); margin-bottom: var(--s2) }
  .code b { font-size: 32px; line-height: 40px; font-weight: 600; letter-spacing: .08em }
  .code span { font-size: 13px; opacity: .85 }
  .pair .btn.filled, form .btn.filled { width: 100% }
  .msg { margin-top: var(--s3); padding: var(--s3); border-radius: var(--r-m); font-size: 14px }
  .msg.err { background: var(--danger-c); color: var(--on-danger-c) } .msg.ok { background: var(--success-c); color: var(--on-success-c) }
  form .msg { margin: 0 0 var(--s3) }
  .ulist { --cols: minmax(0, 1fr) 160px 96px }
  .hint { margin: calc(-1 * var(--s2)) 0 var(--s3) }
  .lbl { display: block; font-size: 13px; font-weight: 500; margin: 0 0 6px }
  form .field { margin-bottom: var(--s3) }
  .warn { display: flex; gap: var(--s2); align-items: flex-start; margin-top: var(--s4); padding: var(--s3) var(--s4); border-radius: var(--r-m); background: var(--warning-c); color: var(--on-warning-c); max-width: 70ch }
  .warn :global(svg) { flex: none; margin-top: 1px }
  .toolbar { margin-bottom: var(--s3) } .search { max-width: 420px }
  .log-chips { margin-bottom: var(--s3) }
  .lg { --cols: 150px 90px minmax(0, 1fr) 120px }
  .more { margin: var(--s4) auto 0; display: flex }
  .toko { max-width: 720px }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) { .two { grid-template-columns: minmax(0, 1fr) } }
  @media (max-width: 599px) { .tabs { margin: 0 calc(-1 * var(--s4)) var(--s4); padding: 0 var(--s2) } .tabs a { flex: 1; justify-content: center; padding: 0 var(--s2) } }
</style>
