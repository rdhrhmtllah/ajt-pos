<script>
  // Verifikasi dua langkah untuk akun yang sedang masuk. Wajib untuk membuka panel dari alamat publik; hanya bisa diatur lewat Tailscale.
  import Icon from './Icon.svelte'
  import Status from './Status.svelte'
  import { get, post } from './api.js'
  import { when } from './fmt.js'
  let { version, now } = $props()

  let data = $state(null)
  let error = $state('')
  const load = async () => { try { data = await get('dua-langkah'); error = '' } catch (e) { if (!data) error = e.message } }
  $effect(() => { void version; load() })

  let setup = $state(null) // { rahasia, qr }
  let codes = $state([])
  let kode = $state('')
  let msg = $state('')
  let busy = $state(false)
  let turningOff = $state(false)
  let copied = $state(false)
  async function run(fn) {
    busy = true; msg = ''
    try { await fn(); kode = ''; await load() } catch (e) { msg = e.message } finally { busy = false }
  }
  const start = () => run(async () => { setup = await post('dua-langkah/mulai') })
  const activate = (e) => { e.preventDefault(); run(async () => { codes = (await post('dua-langkah/aktifkan', { kode })).cadangan; setup = null }) }
  const disable = (e) => { e.preventDefault(); run(async () => { await post('dua-langkah/matikan', { kode }); turningOff = false; codes = [] }) }
  async function copy() { try { await navigator.clipboard.writeText(codes.join('\n')); copied = true; setTimeout(() => (copied = false), 2000) } catch { /* tidak tersedia */ } }
</script>

{#if !data}<Status {error} onretry={load} rows={3} />
{:else}
<div class="two">
  <section class="card card-pad" aria-labelledby="h-2fa">
    <div class="card-head"><h2 id="h-2fa">Verifikasi dua langkah</h2><span class="badge {data.aktif ? 'success' : 'warning'}">{data.aktif ? 'Aktif' : 'Belum aktif'}</span></div>
    {#if codes.length}
      <p>Simpan kode cadangan ini di tempat aman. Kode hanya ditampilkan sekali, dan tiap kode bisa dipakai satu kali saat HP authenticator tidak ada.</p>
      <ul class="codes">{#each codes as c}<li>{c}</li>{/each}</ul>
      <div class="acts"><button class="btn outlined" onclick={copy}><Icon name="copy" size={18} />{copied ? 'Tersalin' : 'Salin semua'}</button>
        <button class="btn filled" onclick={() => (codes = [])}>Sudah saya simpan</button></div>
    {:else if setup}
      <ol class="steps"><li>Buka Google Authenticator atau aplikasi sejenis di HP.</li><li>Pindai kode QR ini, atau ketik kuncinya.</li><li>Masukkan 6 angka yang muncul.</li></ol>
      <img class="qr" src={setup.qr} alt="Kode QR untuk aplikasi authenticator" width="220" height="220" />
      <p class="key">{setup.rahasia.match(/.{4}/g).join(' ')}</p>
      <form onsubmit={activate}>
        <label class="lbl" for="k-a">Kode 6 angka</label>
        <div class="field"><input id="k-a" inputmode="numeric" autocomplete="one-time-code" maxlength="7" bind:value={kode} /></div>
        <div class="acts"><button type="button" class="btn text" onclick={() => { setup = null; msg = '' }}>Batal</button>
          <button class="btn filled" disabled={busy || !kode.trim()}>{busy ? 'Memeriksa…' : 'Aktifkan'}</button></div>
      </form>
    {:else if data.aktif}
      <p>Setiap masuk ke web admin perlu sandi dan kode dari aplikasi authenticator. Sisa kode cadangan: <b>{data.sisa_cadangan}</b>.</p>
      {#if data.publik}<p class="muted">Untuk mengganti authenticator, buka panel lewat alamat Tailscale.</p>
      {:else if turningOff}
        <form onsubmit={disable}>
          <label class="lbl" for="k-m">Kode authenticator atau kode cadangan</label>
          <div class="field"><input id="k-m" autocomplete="one-time-code" bind:value={kode} /></div>
          <div class="acts"><button type="button" class="btn text" onclick={() => { turningOff = false; msg = '' }}>Batal</button>
            <button class="btn filled" disabled={busy || !kode.trim()}>Matikan</button></div>
        </form>
      {:else}<button class="btn outlined" onclick={() => (turningOff = true)}>Matikan atau ganti authenticator</button>{/if}
    {:else}
      <p>Wajib aktif sebelum akun ini bisa masuk dari internet. Setelah aktif, sandi yang bocor saja tidak cukup untuk masuk.</p>
      <button class="btn filled" disabled={busy} onclick={start}>Aktifkan</button>
    {/if}
    {#if msg}<p class="msg err" role="alert">{msg}</p>{/if}
  </section>

  <section class="card card-pad" aria-labelledby="h-rw">
    <div class="card-head"><h2 id="h-rw">Riwayat masuk akun ini</h2></div>
    <ul class="hist">
      {#each data.riwayat as r}
        <li><span class="res" class:bad={r.hasil.endsWith('salah')}>{r.hasil[0].toUpperCase() + r.hasil.slice(1)}</span><small>{when(r.at, now)} · {r.ip}</small></li>
      {:else}<li class="muted">Belum ada catatan.</li>{/each}
    </ul>
    <p class="muted t-body-s">Kalau ada yang tidak Anda kenali, ganti sandi di tab Akun. Perangkat web lain langsung keluar.</p>
  </section>
</div>
{/if}

<style>
  .two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--s4); align-items: start }
  section > p { margin: 0 0 var(--s4) }
  .steps { margin: 0 0 var(--s4); padding-left: 20px } .steps li { margin-bottom: var(--s1) }
  .qr { display: block; margin: 0 auto var(--s3); background: #fff; border-radius: var(--r-m) }
  .key { text-align: center; font-family: ui-monospace, monospace; overflow-wrap: anywhere }
  .codes { list-style: none; margin: 0 0 var(--s4); padding: 0; display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: var(--s2); font-family: ui-monospace, monospace }
  .lbl { display: block; font-size: 13px; font-weight: 500; margin: 0 0 6px }
  .field { margin-bottom: var(--s3) }
  .acts { display: flex; justify-content: flex-end; gap: var(--s2); flex-wrap: wrap }
  .hist { list-style: none; margin: 0 0 var(--s3); padding: 0 } .hist li { padding: var(--s2) 0; border-bottom: 1px solid var(--outline-variant) }
  .hist small { display: block; overflow-wrap: anywhere } .res { font-weight: 500 } .res.bad { color: var(--danger) }
  .msg.err { margin: var(--s3) 0 0; padding: var(--s3); border-radius: var(--r-m); font-size: 14px; background: var(--danger-c); color: var(--on-danger-c) }
  @media (max-width: 1199px) { .two { grid-template-columns: minmax(0, 1fr) } }
</style>
