<script>
  // Akun: satu akun untuk web admin dan aplikasi kasir. Peran menentukan hak akses di keduanya.
  import Icon from './Icon.svelte'
  import Status from './Status.svelte'
  import { get, post } from './api.js'
  import { dateFull, ago } from './fmt.js'
  let { version, now } = $props()

  let data = $state(null)
  let error = $state('')
  const load = async () => { try { data = await get('pengguna'); error = '' } catch (e) { if (!data) error = e.message } }
  $effect(() => { void version; load() })

  const blank = () => ({ nama: '', tampil: '', peran: 'kasir', sandi: '', ulang: '', baru: true })
  let form = $state(blank())
  let msg = $state({ ok: '', err: '' })
  let busy = $state('')
  const roleName = (id) => data?.roles.find((r) => r.id === id)?.name ?? 'Tanpa peran'

  function edit(u) {
    form = { nama: u.name, tampil: u.tampil, peran: u.peran || 'kasir', sandi: '', ulang: '', baru: false }
    msg = { ok: '', err: '' }
    document.getElementById('akun-form')?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
  }
  async function save(e) {
    e.preventDefault(); msg = { ok: '', err: '' }
    if (!form.nama.trim()) { msg.err = 'Isi nama pengguna.'; return }
    if ((form.baru || form.sandi) && form.sandi.length < 10) { msg.err = 'Sandi minimal 10 karakter.'; return }
    if (form.sandi !== form.ulang) { msg.err = 'Ulangi sandi tidak sama.'; return }
    busy = 'save'
    const body = { nama: form.nama.trim(), sandi: form.sandi, ulang: form.ulang }
    if (data.bisaKelola) { body.tampil = form.tampil; body.peran = form.peran }
    try { const r = await post('pengguna', body); msg.ok = r.message; form = blank(); await load() }
    catch (err) { msg.err = err.message } finally { busy = '' }
  }
  let resetFor = $state('')
  async function reset2(u) {
    busy = u.name
    try { await post('dua-langkah/reset', { nama: u.name }); resetFor = ''; error = ''; await load() }
    catch (err) { error = err.message } finally { busy = '' }
  }
  async function setActive(u, aktif) {
    busy = u.name
    try { await post('pengguna', { nama: u.name, aktif }); await load() }
    catch (err) { error = err.message } finally { busy = '' }
  }
</script>

{#if !data}<Status {error} onretry={load} rows={3} />
{:else}
<div class="two">
  <section class="card dl ulist" aria-label="Akun">
    <div class="dl-head"><span>Akun</span><span>Peran</span><span class="r"></span></div>
    {#each data.users as u (u.name)}
      <div class="dl-row" class:off={u.disabled_at}>
        <span class="m-main"><span class="strong">{u.tampil || u.name}</span>
          <small>{u.name}{u.name === data.me ? ' (akun Anda)' : ''}</small>
          <small>{u.disabled_at ? `Nonaktif sejak ${dateFull(u.disabled_at)}` : u.hp ? `Login di ${u.hp} HP, terakhir dipakai ${u.hp_terakhir ? ago(u.hp_terakhir, now) : '—'}` : 'Belum login di HP'}</small></span>
        <span class="m-sub"><span class="badge">{roleName(u.peran)}</span>{#if u.dua_langkah} <span class="badge success">2 langkah</span>{/if}</span>
        <span class="r acts">
          {#if data.bisaKelola}
            <button class="btn text" onclick={() => edit(u)}>Ubah</button>
            {#if u.name !== data.me}
              {#if u.dua_langkah}
                {#if resetFor === u.name}<button class="btn text danger-t" disabled={busy === u.name} onclick={() => reset2(u)}>Ya, reset</button>
                {:else}<button class="btn text" onclick={() => (resetFor = u.name)}>Reset 2 langkah</button>{/if}
              {/if}
              {#if u.disabled_at}<button class="btn text" disabled={busy === u.name} onclick={() => setActive(u, true)}>Aktifkan</button>
              {:else}<button class="btn text danger-t" disabled={busy === u.name} onclick={() => setActive(u, false)}>Nonaktifkan</button>{/if}
            {/if}
          {:else if u.name === data.me}<button class="btn text" onclick={() => edit(u)}>Ganti sandi</button>{/if}
        </span>
      </div>
    {/each}
    {#if error}<p class="msg err">{error}</p>{/if}
  </section>

  <form id="akun-form" class="card card-pad" onsubmit={save} novalidate aria-labelledby="h-akun">
    <div class="card-head"><h2 id="h-akun">{form.baru ? 'Tambah akun' : `Ubah akun ${form.nama}`}</h2>{#if !form.baru}<button type="button" class="btn text" onclick={() => (form = blank())}>Akun baru</button>{/if}</div>
    <p class="muted t-body-s hint">Akun dipakai untuk login di aplikasi kasir dan, bila perannya mengizinkan, di web admin ini.</p>
    <label class="lbl" for="a-n">Nama pengguna (untuk login)</label>
    <div class="field"><input id="a-n" autocomplete="off" autocapitalize="none" bind:value={form.nama} disabled={!form.baru} /></div>
    {#if data.bisaKelola}
      <label class="lbl" for="a-t">Nama di nota dan riwayat</label>
      <div class="field"><input id="a-t" autocomplete="off" bind:value={form.tampil} placeholder={form.nama || 'mis. Rina'} /></div>
      <label class="lbl" for="a-r">Peran</label>
      <div class="field"><select id="a-r" bind:value={form.peran}>{#each data.roles as r}<option value={r.id}>{r.name}</option>{/each}</select></div>
    {/if}
    <label class="lbl" for="a-p">{form.baru ? 'Sandi (minimal 10 karakter)' : 'Sandi baru (kosongkan bila tidak diganti)'}</label>
    <div class="field"><input id="a-p" type="password" autocomplete="new-password" bind:value={form.sandi} /></div>
    <label class="lbl" for="a-u">Ulangi sandi</label>
    <div class="field"><input id="a-u" type="password" autocomplete="new-password" bind:value={form.ulang} /></div>
    {#if msg.err}<p class="msg err" role="alert">{msg.err}</p>{/if}
    {#if msg.ok}<p class="msg ok" role="status">{msg.ok}</p>{/if}
    <button class="btn filled" type="submit" disabled={busy === 'save'}>{busy === 'save' ? 'Menyimpan…' : 'Simpan akun'}</button>
  </form>
</div>
{#if data.users.some((u) => u.name.toLowerCase() === 'admin' && !u.disabled_at)}
  <p class="warn"><Icon name="warning" size={20} /><span>Akun <b>admin</b> dibuat untuk uji. Ganti sandinya atau nonaktifkan sebelum web admin dipakai toko.</span></p>
{/if}
{/if}

<style>
  .two { display: grid; grid-template-columns: minmax(0, 3fr) minmax(320px, 2fr); gap: var(--s4); align-items: start }
  .ulist { --cols: minmax(0, 1fr) 120px 200px }
  .m-main small { display: block }
  .dl-row.off { opacity: .65 }
  .acts { display: flex; justify-content: flex-end; gap: var(--s1); flex-wrap: wrap }
  .danger-t { color: var(--danger) }
  .hint { margin: calc(-1 * var(--s2)) 0 var(--s3) }
  .lbl { display: block; font-size: 13px; font-weight: 500; margin: 0 0 6px }
  form .field { margin-bottom: var(--s3) }
  form .btn.filled { width: 100% }
  .msg { margin: 0 0 var(--s3); padding: var(--s3); border-radius: var(--r-m); font-size: 14px }
  .msg.err { background: var(--danger-c); color: var(--on-danger-c) } .msg.ok { background: var(--success-c); color: var(--on-success-c) }
  section .msg { margin: var(--s3) }
  .warn { display: flex; gap: var(--s2); align-items: flex-start; margin-top: var(--s4); padding: var(--s3) var(--s4); border-radius: var(--r-m); background: var(--warning-c); color: var(--on-warning-c); max-width: 70ch }
  .warn :global(svg) { flex: none; margin-top: 1px }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) { .two { grid-template-columns: minmax(0, 1fr) } }
</style>
