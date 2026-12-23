<script>
  import { onMount } from 'svelte'
  import Icon from './Icon.svelte'
  import { devices, users, auditLog } from './data.js'
  let { tab = '' } = $props()

  const TABS = [['perangkat', 'Perangkat'], ['pengguna', 'Pengguna'], ['log', 'Log'], ['toko', 'Toko']]
  const active = $derived(TABS.some((t) => t[0] === tab) ? tab : 'perangkat')
  let code = $state('')
  let left = $state(0)
  let logFilter = $state('')
  onMount(() => { const t = setInterval(() => { if (left > 0) left -= 1; if (left === 0) code = '' }, 1000); return () => clearInterval(t) })
  const newCode = () => { code = String(Math.floor(100000 + Math.random() * 900000)).replace(/(\d{3})(\d{3})/, '$1 $2'); left = 600 }
  const mmss = (s) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
  const kinds = { jual: ['Penjualan', 'info'], servis: ['Servis', 'received'], stok: ['Stok', 'warning'], batal: ['Pembatalan', 'danger'], akun: ['Akun', ''] }
  const log = $derived(auditLog.filter((l) => !logFilter || l[3] === logFilter))
</script>

<div class="tabs" role="tablist" aria-label="Bagian pengaturan">
  {#each TABS as [k, l]}<a role="tab" href="#pengaturan/{k}" aria-selected={active === k}>{l}</a>{/each}
</div>

{#if active === 'perangkat'}
  <div class="two">
    <section class="card card-pad" aria-labelledby="h-dev">
      <div class="card-head"><h2 id="h-dev">HP kasir yang terhubung</h2></div>
      <ul class="devs">
        {#each devices as d}
          <li class:off={!d.active}>
            <span class="ic"><Icon name="sync" size={20} /></span>
            <span class="tx"><b>{d.name}</b><small>{d.note} · dipasangkan {d.paired}</small><small>{d.active ? `kiriman terakhir ${d.last}` : `dicabut ${d.revoked}`}</small></span>
            {#if d.active}<span class="badge success">Aktif</span>{:else}<span class="badge">Dicabut</span>{/if}
          </li>
        {/each}
      </ul>
      <p class="muted t-body-s">Mencabut perangkat menghentikan kirimannya. Data yang sudah masuk tetap tersimpan.</p>
    </section>

    <section class="card card-pad pair" aria-labelledby="h-pair">
      <div class="card-head"><h2 id="h-pair">Hubungkan HP kasir</h2></div>
      <ol class="steps">
        <li>Buat kode di sini.</li>
        <li>Di HP kasir, buka Setelan, lalu Server pusat.</li>
        <li>Masukkan alamat server dan kode ini. Kode berlaku 10 menit.</li>
      </ol>
      {#if code}
        <div class="code" aria-live="polite"><b>{code}</b><span class="muted t-body-s">berlaku {mmss(left)} lagi</span></div>
        <button class="btn text" onclick={newCode}>Buat kode baru</button>
      {:else}
        <button class="btn filled" onclick={newCode}>Buat kode pemasangan</button>
      {/if}
    </section>
  </div>
{:else if active === 'pengguna'}
  <section class="card dl" style="--cols: minmax(0, 1fr) 180px 160px 120px" aria-label="Pengguna web">
    <div class="dl-head"><span>Nama pengguna</span><span>Terakhir masuk</span><span>Dibuat</span><span class="r">Status</span></div>
    {#each users as u}
      <div class="dl-row">
        <span class="m-main strong">{u.name}</span><span class="m-sub">{u.last}</span><span class="muted">{u.created}</span>
        <span class="r m-num">{#if u.dev}<span class="badge warning">Akun uji</span>{:else}<span class="badge success">Aktif</span>{/if}</span>
      </div>
    {/each}
  </section>
  <p class="warn"><Icon name="warning" size={20} /><span>Akun <b>admin</b> memakai kata sandi uji. Hapus atau ganti kata sandinya sebelum web admin dipakai toko.</span></p>
{:else if active === 'log'}
  <div class="chips log-chips" role="group" aria-label="Jenis aktivitas">
    <button class="chip" aria-pressed={!logFilter} onclick={() => (logFilter = '')}>{#if !logFilter}<Icon name="check" size={18} />{/if}Semua</button>
    {#each Object.entries(kinds) as [k, [l]]}<button class="chip" aria-pressed={logFilter === k} onclick={() => (logFilter = logFilter === k ? '' : k)}>{#if logFilter === k}<Icon name="check" size={18} />{/if}{l}</button>{/each}
  </div>
  <section class="card dl" style="--cols: 64px 80px minmax(0, 1fr) 120px" aria-label="Log aktivitas hari ini">
    <div class="dl-head"><span>Jam</span><span>Petugas</span><span>Aktivitas</span><span class="r">Jenis</span></div>
    {#each log as [t, who, what, k] (t)}
      <div class="dl-row"><span class="muted m-num2">{t}</span><span class="strong m-sub">{who}</span><span class="m-main">{what}</span><span class="r m-num"><span class="badge {kinds[k][1]}">{kinds[k][0]}</span></span></div>
    {:else}
      <div class="dl-empty"><b>Belum ada aktivitas jenis ini hari ini</b>Pilih jenis lain atau Semua.</div>
    {/each}
  </section>
{:else}
  <section class="card card-pad toko" aria-labelledby="h-toko">
    <div class="card-head"><h2 id="h-toko">Data toko</h2><span class="muted t-body-s">diatur di aplikasi kasir</span></div>
    <dl class="facts">
      <div><dt>Nama toko</dt><dd>AJT Elektronik</dd></div>
      <div><dt>Kota</dt><dd>Lubuklinggau</dd></div>
      <div class="wide"><dt>Catatan di struk</dt><dd>Barang yang sudah dibeli tidak dapat ditukar kecuali rusak dari pabrik.</dd></div>
      <div><dt>Zona waktu</dt><dd>WIB (UTC+7)</dd></div>
      <div><dt>Versi aplikasi kasir</dt><dd>0.8.0</dd></div>
    </dl>
  </section>
{/if}

<style>
  .tabs { display: flex; gap: var(--s1); border-bottom: 1px solid var(--outline-variant); margin-bottom: var(--s5); overflow-x: auto; scrollbar-width: none }
  .tabs a { position: relative; height: 48px; padding: 0 var(--s4); display: inline-flex; align-items: center; color: var(--on-surface-variant); font-weight: 500; white-space: nowrap; border-radius: var(--r-xs) var(--r-xs) 0 0; transition: background var(--dur) var(--ease) }
  .tabs a:hover { background: color-mix(in srgb, var(--on-surface) 6%, transparent) }
  .tabs a[aria-selected="true"] { color: var(--primary) }
  .tabs a[aria-selected="true"]::after { content: ''; position: absolute; left: var(--s4); right: var(--s4); bottom: 0; height: 3px; border-radius: 3px 3px 0 0; background: var(--primary) }
  .two { display: grid; grid-template-columns: minmax(0, 3fr) minmax(300px, 2fr); gap: var(--s4); align-items: start }
  .devs li { display: flex; align-items: center; gap: var(--s3); padding: var(--s3) 0; border-bottom: 1px solid var(--outline-variant) }
  .devs li:last-child { border-bottom: 0; margin-bottom: var(--s2) }
  .devs li.off { opacity: .7 }
  .ic { width: 40px; height: 40px; border-radius: var(--r-s); background: var(--secondary-container); color: var(--on-secondary-container); display: grid; place-items: center; flex: none }
  .tx { flex: 1; display: flex; flex-direction: column; min-width: 0 } .tx b { font-weight: 500 } .tx small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .steps { list-style: decimal; padding-left: 20px; margin-bottom: var(--s4); display: grid; gap: 6px; color: var(--on-surface-variant) }
  .code { display: flex; flex-direction: column; align-items: center; gap: 4px; padding: var(--s4); border-radius: var(--r-m); background: var(--primary-container); color: var(--on-primary-container); margin-bottom: var(--s2) }
  .code b { font-size: 32px; line-height: 40px; font-weight: 600; letter-spacing: .08em }
  .code .muted { color: var(--on-primary-container); opacity: .8 }
  .pair .btn.filled { width: 100% }
  .warn { display: flex; gap: var(--s2); align-items: flex-start; margin-top: var(--s3); padding: var(--s3) var(--s4); border-radius: var(--r-m); background: var(--warning-c); color: var(--on-warning-c); max-width: 70ch }
  .warn :global(svg) { flex: none; margin-top: 1px }
  .log-chips { margin-bottom: var(--s3) }
  .toko { max-width: 720px }
  .strong { font-weight: 500 }
  @media (max-width: 1199px) { .two { grid-template-columns: minmax(0, 1fr) } }
  @media (max-width: 599px) { .tabs { margin: 0 calc(-1 * var(--s4)) var(--s4); padding: 0 var(--s2) } }
</style>
