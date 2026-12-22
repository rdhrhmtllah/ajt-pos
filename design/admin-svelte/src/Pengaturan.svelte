<script>
  import { onDestroy } from 'svelte'
  import { slide } from 'svelte/transition'
  import { devices as dev0, users as users0, auditLog } from './data.js'

  const tabs = [['perangkat', 'Perangkat'], ['pengguna', 'Pengguna'], ['log', 'Log aktivitas'], ['toko', 'Toko']]
  let tab = $state(location.hash.split('/')[1] || 'perangkat')
  let devices = $state(dev0.map((d) => ({ ...d })))
  let users = $state(users0.map((u) => ({ ...u })))
  let code = $state(null)
  let left = $state(0)
  let confirm = $state(null)
  let form = $state({ name: '', pass: '', again: '' })
  let msg = $state(null)
  let q = $state('')
  let kind = $state('')

  let timer
  function newCode() {
    const abc = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789'
    const r = () => Array.from({ length: 4 }, () => abc[Math.floor(Math.random() * abc.length)]).join('')
    code = `${r()}-${r()}`
    left = 600
    clearInterval(timer)
    timer = setInterval(() => { left -= 1; if (left <= 0) { clearInterval(timer); code = null } }, 1000)
  }
  onDestroy(() => clearInterval(timer))
  const mmss = (s) => `${Math.floor(s / 60)}.${String(s % 60).padStart(2, '0')}`

  function revoke(d) { d.active = false; d.revoked = 'hari ini, 14.20'; confirm = null }
  function save(e) {
    e.preventDefault()
    if (form.pass.length < 10) return (msg = { bad: true, t: 'Sandi minimal 10 karakter.' })
    if (form.pass !== form.again) return (msg = { bad: true, t: 'Ulangi sandi tidak sama.' })
    const u = users.find((x) => x.name.toLowerCase() === form.name.trim().toLowerCase())
    if (u) msg = { t: `Sandi ${u.name} diganti.` }
    else { users.push({ name: form.name.trim(), last: 'belum pernah', created: 'hari ini' }); msg = { t: `Pengguna ${form.name.trim()} ditambahkan.` } }
    form = { name: '', pass: '', again: '' }
  }
  const kinds = { jual: 'Penjualan', batal: 'Pembatalan', stok: 'Stok', servis: 'Servis', akun: 'Akun' }
  const log = $derived(auditLog.filter(([, who, what, k]) => (!kind || k === kind) && (!q.trim() || (who + ' ' + what).toLowerCase().includes(q.trim().toLowerCase()))))
</script>

<div class="u-head"><div><h1>Pengaturan</h1><p>Perangkat kasir, akun web admin, dan catatan kegiatan di toko.</p></div></div>

<div class="tabs" role="tablist">
  {#each tabs as [k, l]}<button role="tab" aria-selected={tab === k} class:on={tab === k} onclick={() => (tab = k)}>{l}</button>{/each}
</div>

{#if tab === 'perangkat'}
  <div class="grid">
    <div class="u-panel flush">
      <table class="u-table">
        <thead><tr><th>HP</th><th class="hide-sm">Terhubung sejak</th><th>Kiriman terakhir</th><th></th></tr></thead>
        <tbody>
          {#each devices as d}
            <tr class:off={!d.active}>
              <td><b>{d.name}</b><small>{d.note}</small></td>
              <td class="hide-sm">{d.paired}</td>
              <td>{#if d.active}<span class="live"></span>{d.last}{:else}<span class="u-chip">dicabut {d.revoked}</span>{/if}</td>
              <td class="n">{#if d.active}<button class="u-btn bad" onclick={() => (confirm = d)}>Cabut akses</button>{/if}</td>
            </tr>
            {#if confirm === d}
              <tr><td colspan="4"><div class="confirm" transition:slide={{ duration: 180 }}>
                <span>Cabut akses <b>{d.name}</b>? HP ini berhenti mengirim data. Data yang sudah masuk tetap tersimpan.</span>
                <span><button class="u-btn" onclick={() => (confirm = null)}>Batal</button> <button class="u-btn pri" onclick={() => revoke(d)}>Cabut akses</button></span>
              </div></td></tr>
            {/if}
          {/each}
        </tbody>
      </table>
    </div>
    <div class="u-panel pair">
      <h2>Hubungkan HP kasir</h2>
      {#if code}
        <p class="code" aria-live="polite">{code}</p>
        <p class="muted">Berlaku {mmss(left)} lagi, sekali pakai.</p>
        <ol><li>Di HP, buka AJT POS → Setelan → <b>Server pusat</b> (mode pemilik).</li><li>Masukkan kode di atas, lalu tekan <b>Hubungkan</b>.</li></ol>
        <button class="u-btn" onclick={newCode}>Buat kode baru</button>
      {:else}
        <p class="muted">Buat kode sekali pakai, lalu masukkan di HP kasir. Data HP mulai terkirim ke sini setelah terhubung.</p>
        <button class="u-btn pri" onclick={newCode}>Buat kode pairing</button>
      {/if}
    </div>
  </div>
{:else if tab === 'pengguna'}
  <div class="grid">
    <div class="u-panel flush">
      <table class="u-table">
        <thead><tr><th>Nama pengguna</th><th>Terakhir masuk</th><th class="hide-sm">Dibuat</th></tr></thead>
        <tbody>{#each users as u}<tr><td><b>{u.name}</b>{#if u.dev}<span class="u-chip warn">akun uji, ganti sebelum dipakai toko</span>{/if}</td><td>{u.last}</td><td class="hide-sm">{u.created}</td></tr>{/each}</tbody>
      </table>
      <p class="muted pad">Semua pengguna bisa melihat semua data, termasuk modal dan laba.</p>
    </div>
    <form class="u-panel" onsubmit={save}>
      <h2>Tambah pengguna atau ganti sandi</h2>
      <label>Nama pengguna<input class="u-select" bind:value={form.name} required autocomplete="username" /></label>
      <label>Sandi baru (minimal 10 karakter)<input class="u-select" type="password" bind:value={form.pass} required autocomplete="new-password" /></label>
      <label>Ulangi sandi<input class="u-select" type="password" bind:value={form.again} required autocomplete="new-password" /></label>
      {#if msg}<p class="msg" class:bad={msg.bad}>{msg.t}</p>{/if}
      <button class="u-btn pri">Simpan</button>
    </form>
  </div>
{:else if tab === 'log'}
  <div class="u-tools">
    <input class="u-search" type="search" placeholder="Cari petugas atau kegiatan" bind:value={q} aria-label="Cari log" />
    <div class="chips"><button class:on={!kind} onclick={() => (kind = '')}>Semua</button>{#each Object.entries(kinds) as [k, l]}<button class:on={kind === k} onclick={() => (kind = k)}>{l}</button>{/each}</div>
  </div>
  <div class="u-panel">
    <p class="day">Hari ini</p>
    <ol class="log">
      {#each log as [t, who, what, k]}<li class={k}><time>{t}</time><span class="dot"></span><div><b>{who}</b> {what.charAt(0).toLowerCase() + what.slice(1)}</div></li>
      {:else}<li class="u-empty">Tidak ada kegiatan yang cocok.</li>{/each}
    </ol>
  </div>
{:else}
  <div class="grid">
    <div class="u-panel">
      <h2>Data toko</h2>
      <dl class="u-facts">
        <div class="wide"><dt>Nama toko</dt><dd>AJT Elektronik</dd></div>
        <div class="wide"><dt>Alamat</dt><dd>Lubuklinggau</dd></div>
        <div><dt>Lebar struk</dt><dd>32 kolom</dd></div><div><dt>Cetak otomatis</dt><dd>Tidak</dd></div>
      </dl>
      <p class="muted pad0">Diubah dari HP kasir (Setelan → Struk). Web admin hanya menampilkan.</p>
    </div>
    <div class="u-panel">
      <h2>Server dan cadangan</h2>
      <dl class="u-facts">
        <div class="wide"><dt>Cadangan terakhir</dt><dd>hari ini, 12.15 · diuji pulih, cocok</dd></div>
        <div><dt>Jadwal</dt><dd>tiap 6 jam</dd></div><div><dt>Disimpan</dt><dd>30 hari</dd></div>
      </dl>
    </div>
  </div>
{/if}

<style>
  .tabs { display: flex; gap: 4px; border-bottom: 1px solid var(--olv); margin-bottom: 16px; overflow-x: auto }
  .tabs button { border: 0; background: none; padding: 10px 14px; font-size: 14px; font-weight: 600; color: var(--muted); cursor: pointer; border-bottom: 3px solid transparent; white-space: nowrap }
  .tabs button.on { color: var(--pri); border-bottom-color: var(--pri) }
  .grid { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(280px, 1fr); gap: 12px; align-items: start }
  tr.off td { color: var(--muted) }
  .live { display: inline-block; width: 8px; height: 8px; border-radius: 50%; background: var(--ok); margin-right: 8px }
  .confirm { display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap; background: var(--badc); padding: 12px 14px; border-radius: 12px; font-size: 13.5px }
  .pair p { margin: 0 0 12px }
  .code { font-size: 34px; font-weight: 780; letter-spacing: .08em; color: var(--pri); margin: 4px 0 2px !important; font-variant-numeric: tabular-nums }
  .pair ol { padding-left: 18px; font-size: 13.5px; margin: 0 0 14px }
  .pad { padding: 12px 14px; margin: 0; font-size: 13px; border-top: 1px solid var(--olv) }
  .pad0 { font-size: 13px; margin-top: 10px }
  .u-chip { margin-left: 8px }
  form { display: grid; gap: 10px }
  label { display: grid; gap: 4px; font-size: 12.5px; color: var(--muted) }
  label .u-select { width: 100%; box-sizing: border-box }
  .msg { font-size: 13px; color: var(--ok); margin: 0 } .msg.bad { color: var(--bad) }
  form .u-btn { justify-self: start }
  .chips { display: flex; gap: 6px; flex-wrap: wrap }
  .chips button { border: 1px solid var(--olv); background: var(--surf); border-radius: 999px; padding: 6px 12px; font-size: 13px; cursor: pointer; color: var(--muted); font-weight: 550 }
  .chips button.on { background: var(--sec); color: var(--onsec); border-color: transparent }
  .day { font-size: 13px; font-weight: 600; color: var(--muted); margin: 0 0 6px }
  .log { list-style: none; margin: 0; padding: 0; position: relative }
  .log li { display: grid; grid-template-columns: 46px 12px minmax(0, 1fr); gap: 12px; padding: 9px 0; font-size: 14px; align-items: start }
  .log li + li { border-top: 1px solid var(--olv) }
  time { color: var(--muted); font-size: 13px }
  .log .dot { width: 10px; height: 10px; border-radius: 50%; background: var(--muted); margin-top: 6px }
  .jual .dot { background: var(--pri) } .batal .dot { background: var(--bad) } .stok .dot { background: var(--warn) } .servis .dot { background: var(--info) } .akun .dot { background: var(--olv) }
  @media (max-width: 1000px) { .grid { grid-template-columns: minmax(0, 1fr) } }
</style>
