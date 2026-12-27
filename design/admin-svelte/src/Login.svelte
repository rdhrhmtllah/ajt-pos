<script>
  import Icon from './Icon.svelte'
  import Logo from './brand/Logo.svelte'
  import { post } from './api.js'
  let { onin } = $props()
  let nama = $state('')
  let sandi = $state('')
  let kode = $state('')
  let askCode = $state(false)
  const focus = (el) => el.focus()
  let busy = $state(false)
  let error = $state('')
  async function submit(e) {
    e.preventDefault()
    if (!nama.trim() || !sandi) { error = 'Isi nama pengguna dan sandi.'; return }
    busy = true; error = ''
    try { await post('masuk', { nama: nama.trim(), sandi, kode }); sandi = kode = ''; onin() }
    catch (err) {
      // Permintaan kode yang pertama bukan kesalahan: cukup tampilkan isiannya.
      if (err.needCode && !askCode) askCode = true
      else { error = err.message; if (err.needCode) kode = '' }
    }
    finally { busy = false }
  }
</script>

<main class="wrap">
  <form class="card box" onsubmit={submit} novalidate>
    <Logo class="brandlogo" />
    <h1 class="t-headline">Masuk ke web admin</h1>
    <p class="muted">Pantau penjualan, stok, dan servis toko dari HP, tablet, atau laptop.</p>
    <label class="lbl" for="nama">Nama pengguna</label>
    <div class="field"><Icon name="person" /><input id="nama" autocomplete="username" autocapitalize="none" spellcheck="false" bind:value={nama} oninput={() => { askCode = false; kode = '' }} /></div>
    <label class="lbl" for="sandi">Sandi</label>
    <div class="field"><Icon name="lock" /><input id="sandi" type="password" autocomplete="current-password" bind:value={sandi} /></div>
    {#if askCode}
      <label class="lbl" for="kode">Kode dari aplikasi authenticator</label>
      <div class="field"><Icon name="lock" /><input id="kode" autocomplete="one-time-code" autocapitalize="characters" spellcheck="false" bind:value={kode} use:focus /></div>
      <p class="muted t-body-s hint">HP authenticator tidak ada? Masukkan salah satu kode cadangan.</p>
    {/if}
    {#if error}<p class="error" role="alert"><Icon name="error" size={18} />{error}</p>{/if}
    <button class="btn filled" type="submit" disabled={busy}>{busy ? 'Memeriksa…' : 'Masuk'}</button>
  </form>
</main>

<style>
  .wrap { min-height: 100vh; display: grid; place-items: center; padding: var(--s5) var(--s4) }
  .box { width: min(400px, 100%); padding: var(--s6) var(--s5); display: flex; flex-direction: column }
  /* Logo lengkap minimal 160 px; ruang kosong di bawah >= 1/4 tinggi logo. */
  .box :global(.brandlogo) { width: 200px; height: auto; margin: var(--s2) auto var(--s5); align-self: center }
  h1 { margin-bottom: 4px; text-align: center } .box > p.muted { margin-bottom: var(--s5); text-align: center }
  .lbl { font-size: 13px; font-weight: 500; margin: 0 0 6px }
  .field { margin-bottom: var(--s4) }
  .hint { margin: calc(-1 * var(--s2)) 0 var(--s4) }
  .error { display: flex; gap: var(--s2); align-items: flex-start; padding: var(--s3); border-radius: var(--r-m); background: var(--danger-c); color: var(--on-danger-c); font-size: 14px; margin-bottom: var(--s4) }
  .error :global(svg) { flex: none; margin-top: 1px }
  .btn.filled { height: 48px; width: 100% }
</style>
