<script>
  import { onMount } from 'svelte'
  import Icon from './Icon.svelte'
  import Logo from './brand/Logo.svelte'
  import Login from './Login.svelte'
  import Ringkasan from './Ringkasan.svelte'
  import Transaksi from './Transaksi.svelte'
  import Stok from './Stok.svelte'
  import Servis from './Servis.svelte'
  import Pelanggan from './Pelanggan.svelte'
  import Laporan from './Laporan.svelte'
  import Kas from './Kas.svelte'
  import Pengaturan from './Pengaturan.svelte'
  import { get, post, setCsrf, whenLoggedOut } from './api.js'
  import { ago } from './fmt.js'

  const NAV = [
    ['ringkasan', 'Ringkasan', 'dashboard'], ['transaksi', 'Transaksi', 'receipt'], ['stok', 'Stok', 'inventory'],
    ['servis', 'Servis', 'build'], ['pelanggan', 'Pelanggan', 'people'], ['kas', 'Kas', 'wallet'], ['laporan', 'Laporan', 'report'], ['pengaturan', 'Pengaturan', 'settings'],
  ]
  const parse = () => {
    const [path, query = ''] = location.hash.slice(1).split('?')
    const [route = 'ringkasan', ...rest] = path.split('/')
    return { route: NAV.some((n) => n[0] === route) ? route : 'ringkasan', id: decodeURIComponent(rest.join('/')), q: Object.fromEntries(new URLSearchParams(query)) }
  }
  let loc = $state(parse())
  let session = $state(null) // null = memuat, false = belum masuk
  let offline = $state('')
  let version = $state(0) // naik setiap ada kiriman baru dari HP: halaman memuat ulang datanya tanpa kedip
  let clock = $state(Date.now())
  let skew = 0 // selisih jam server − jam perangkat
  let dark = $state(false)
  let more = $state(false)
  try { dark = localStorage.getItem('ajt-tema') === 'gelap' } catch { /* tidak tersedia */ }

  $effect(() => {
    document.documentElement.dataset.theme = dark ? 'gelap' : 'terang'
    try { localStorage.setItem('ajt-tema', dark ? 'gelap' : 'terang') } catch { /* tidak tersedia */ }
  })

  let stamp = ''
  async function loadSession() {
    try {
      const s = await get('sesi')
      setCsrf(s.csrf)
      skew = s.now - Date.now()
      const next = `${s.last_sync ?? ''}|${s.activity?.at ?? ''}`
      if (stamp && next !== stamp) version += 1
      stamp = next
      session = s
      offline = ''
    } catch (e) {
      if (e.status === 401) session = false
      else if (session) offline = e.message
      else { offline = e.message; session = session ?? null }
    }
  }
  whenLoggedOut(() => { session = false; stamp = '' })

  onMount(() => {
    loadSession()
    const onHash = () => { loc = parse(); more = false }
    const onKey = (e) => { if (e.key === 'Escape') more = false }
    const onVisible = () => { if (document.visibilityState === 'visible' && session) loadSession() }
    addEventListener('hashchange', onHash)
    addEventListener('keydown', onKey)
    document.addEventListener('visibilitychange', onVisible)
    const poll = setInterval(() => { if (session && document.visibilityState === 'visible') loadSession() }, 15000)
    const tick = setInterval(() => (clock = Date.now()), 10000)
    return () => {
      removeEventListener('hashchange', onHash); removeEventListener('keydown', onKey)
      document.removeEventListener('visibilitychange', onVisible); clearInterval(poll); clearInterval(tick)
    }
  })
  let prevRoute = loc.route
  $effect(() => { if (loc.route !== prevRoute) { prevRoute = loc.route; window.scrollTo(0, 0) } })

  async function logout() {
    try { await post('keluar') } catch { /* sesi mungkin sudah berakhir */ }
    session = false; stamp = ''
  }
  const now = $derived(clock + skew)
  const sync = $derived.by(() => {
    if (!session) return { tone: '', title: '', sub: '' }
    if (!session.active_devices) return { tone: 'off', title: 'Belum ada HP kasir', sub: 'hubungkan di Pengaturan' }
    if (!session.last_sync) return { tone: 'warn', title: 'HP kasir belum mengirim', sub: 'menunggu kiriman pertama' }
    const stale = now - session.last_sync > 30 * 60_000
    return { tone: stale ? 'warn' : 'ok', title: stale ? 'HP kasir lama tidak mengirim' : 'HP kasir terhubung', sub: `kiriman terakhir ${ago(session.last_sync, now)}` }
  })
  const title = $derived(NAV.find((n) => n[0] === loc.route)[1])
  $effect(() => { document.title = session ? `${title} · ${session.store.name}` : 'Masuk · AJT POS' })
</script>

{#if session === false}
  <Login onin={loadSession} />
{:else if session === null}
  <div class="boot" aria-busy="true">
    {#if offline}<p class="muted">{offline}</p><button class="btn tonal" onclick={loadSession}>Coba lagi</button>{:else}<Logo variant="mark" class="bootmark" />{/if}
  </div>
{:else}
<div class="app">
  <nav class="nav" aria-label="Menu utama">
    <div class="brand">
      <Logo variant="mark" class="navmark" />
      <span class="name"><b>{session.store.name}</b><small>{session.store.address || 'Web admin'}</small></span>
    </div>
    {#each NAV as [k, label, icon], i}
      <a href="#{k}" class="item" class:extra={i >= 4} aria-current={loc.route === k ? 'page' : undefined}>
        <span class="ind"><Icon name={icon} /></span><span class="lbl">{label}</span>
      </a>
    {/each}
    <button class="item more" aria-expanded={more} aria-current={NAV.slice(4).some((n) => n[0] === loc.route) ? 'page' : undefined} onclick={() => (more = !more)}>
      <span class="ind"><Icon name="more" /></span><span class="lbl">Lainnya</span>
    </button>
    <div class="foot" title="{sync.title}, {sync.sub}" role="status" aria-label="{sync.title}, {sync.sub}">
      <span class="dot {sync.tone}"></span>
      <span><b>{sync.title}</b><small>{sync.sub}</small></span>
    </div>
  </nav>

  {#if more}
    <div class="more-scrim" onclick={() => (more = false)} role="presentation"></div>
    <nav class="more-menu card" aria-label="Menu lainnya">
      {#each NAV.slice(4) as [k, label, icon]}
        <a href="#{k}" aria-current={loc.route === k ? 'page' : undefined}><Icon name={icon} />{label}</a>
      {/each}
      <button class="out" onclick={logout}><Icon name="logout" />Keluar ({session.user})</button>
    </nav>
  {/if}

  <div class="main">
    <header class="top">
      <h1 class="t-headline">{title}</h1>
      {#if session.activity}
        <div class="activity" aria-live="polite" title="Aktivitas terakhir dari HP kasir: {session.activity.who} {session.activity.text}, {ago(session.activity.at, now)}">
          <span class="dot {sync.tone}" aria-hidden="true"></span>
          <span class="txt"><b>{session.activity.who}</b> {session.activity.text}</span><span class="muted when">{ago(session.activity.at, now)}</span>
        </div>
      {/if}
      <button class="icon-btn" onclick={() => (dark = !dark)} aria-label={dark ? 'Pakai tema terang' : 'Pakai tema gelap'} title={dark ? 'Tema terang' : 'Tema gelap'}><Icon name={dark ? 'light' : 'dark'} /></button>
      <button class="icon-btn logout" onclick={logout} aria-label="Keluar ({session.user})" title="Keluar ({session.user})"><Icon name="logout" /></button>
    </header>
    {#if offline}<p class="offline" role="status"><Icon name="warning" size={18} />{offline} Data di layar mungkin belum terbaru.</p>{/if}

    <main>
      {#key loc.route}
        {#if loc.route === 'ringkasan'}<Ringkasan {version} {now} />
        {:else if loc.route === 'transaksi'}<Transaksi {version} {now} id={loc.id} q={loc.q} />
        {:else if loc.route === 'stok'}<Stok {version} {now} id={loc.id} q={loc.q} />
        {:else if loc.route === 'servis'}<Servis {version} {now} id={loc.id} q={loc.q} />
        {:else if loc.route === 'pelanggan'}<Pelanggan {version} {now} id={loc.id} />
        {:else if loc.route === 'kas'}<Kas {version} {now} />
        {:else if loc.route === 'laporan'}<Laporan {version} {now} q={loc.q} />
        {:else}<Pengaturan {version} {now} tab={loc.id} onchange={loadSession} />{/if}
      {/key}
    </main>
  </div>
</div>
{/if}

<style>
  .boot { min-height: 100vh; display: grid; place-content: center; justify-items: center; gap: var(--s3) }
  .app { min-height: 100vh; display: grid; grid-template-columns: 264px minmax(0, 1fr) }
  .nav { position: sticky; top: 0; height: 100vh; display: flex; flex-direction: column; gap: 2px; padding: var(--s3); background: var(--sc-low); border-right: 1px solid var(--outline-variant); z-index: 10 }
  .brand { display: flex; align-items: center; gap: var(--s3); padding: var(--s2) var(--s3) var(--s4); min-width: 0 }
  .brand :global(.navmark) { width: 40px; height: 40px }
  .boot :global(.bootmark) { width: 48px; height: 48px }
  .name { min-width: 0 } .name b { display: block; font-size: 15px; line-height: 20px; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap }
  .name small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .item { display: flex; align-items: center; gap: var(--s3); height: 48px; padding: 0 var(--s4); border-radius: var(--r-full); color: var(--on-surface-variant); font-size: 14px; font-weight: 500; border: 0; background: none; cursor: pointer; transition: background var(--dur) var(--ease) }
  .item:hover { background: color-mix(in srgb, var(--on-surface) 6%, transparent) }
  .item[aria-current="page"] { background: var(--secondary-container); color: var(--on-secondary-container); font-weight: 600 }
  .item .ind { display: grid; place-items: center }
  .item.more { display: none }
  .foot { margin-top: auto; display: flex; align-items: flex-start; gap: var(--s3); padding: var(--s3); border-top: 1px solid var(--outline-variant); font-size: 13px; line-height: 18px }
  .foot b { display: block; font-weight: 500 } .foot small { color: var(--on-surface-variant); font-size: 12px }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--outline); flex: none; margin-top: 6px }
  .dot.ok { background: var(--success); box-shadow: 0 0 0 4px color-mix(in srgb, var(--success) 20%, transparent) }
  .dot.warn { background: var(--warning) }

  .main { min-width: 0; display: flex; flex-direction: column }
  .top { position: sticky; top: 0; z-index: 5; display: flex; align-items: center; gap: var(--s3); height: 72px; padding: 0 var(--s6); background: color-mix(in srgb, var(--bg) 92%, transparent); backdrop-filter: blur(8px) }
  .top h1 { flex: 1; min-width: 0 }
  .activity { display: flex; align-items: center; gap: var(--s2); max-width: 52ch; height: 36px; padding: 0 var(--s3); border-radius: var(--r-full); background: var(--surface); border: 1px solid var(--outline-variant); font-size: 13px; white-space: nowrap; min-width: 0 }
  .activity .dot { margin-top: 0 }
  .activity .txt { overflow: hidden; text-overflow: ellipsis; min-width: 0 }
  .activity b { font-weight: 600 }
  .when { flex: none } .when::before { content: '·'; margin-right: 6px }
  .offline { display: flex; align-items: center; gap: var(--s2); margin: 0 var(--s6) var(--s3); padding: var(--s2) var(--s3); border-radius: var(--r-m); background: var(--warning-c); color: var(--on-warning-c); font-size: 13px }
  main { padding: 0 var(--s6) var(--s6); max-width: 1440px; width: 100%; flex: 1 }
  .more-scrim, .more-menu { display: none }

  @media (max-width: 1199px) {
    .app { grid-template-columns: 88px minmax(0, 1fr) }
    .nav { align-items: center; padding: var(--s3) 0; gap: var(--s1) }
    .brand { padding: var(--s2) 0 var(--s4) } .name, .foot span:last-child { display: none }
    .item { flex-direction: column; gap: 4px; height: auto; width: 80px; padding: 0 0 var(--s2); border-radius: 0; background: none !important; font-size: 12px; line-height: 16px }
    .item .ind { width: 56px; height: 32px; border-radius: var(--r-full); transition: background var(--dur) var(--ease) }
    .item:hover .ind { background: color-mix(in srgb, var(--on-surface) 8%, transparent) }
    .item[aria-current="page"] .ind { background: var(--secondary-container) }
    .item[aria-current="page"] { color: var(--on-surface) }
    .foot { border: 0; justify-content: center; padding: var(--s4) 0 }
    .top { padding: 0 var(--s5) } main { padding: 0 var(--s5) var(--s5) } .offline { margin: 0 var(--s5) var(--s3) }
    .activity { max-width: 40ch }
  }
  @media (max-width: 839px) { .activity .txt { display: none } .activity .when::before { content: none } }

  @media (max-width: 599px) {
    .app { grid-template-columns: minmax(0, 1fr) }
    .nav { position: fixed; inset: auto 0 0 0; top: auto; height: auto; flex-direction: row; justify-content: space-around; padding: var(--s2) 0 calc(var(--s3) + env(safe-area-inset-bottom)); border-right: 0; border-top: 1px solid var(--outline-variant); background: var(--sc) }
    .brand, .foot, .item.extra { display: none }
    .item, .item.more { display: flex; width: auto; flex: 1; padding: 0 }
    .item .ind { width: 64px }
    .top { height: 64px; padding: 0 var(--s1) 0 var(--s4); gap: 0 }
    .top h1 { font-size: 22px; line-height: 28px }
    .top .logout { display: none }
    .activity { margin-right: var(--s1) }
    main { padding: 0 var(--s4) 112px } .offline { margin: 0 var(--s4) var(--s3) }
    .more-scrim { display: block; position: fixed; inset: 0; z-index: 11 }
    .more-menu { display: grid; border: 0; position: fixed; right: var(--s3); bottom: calc(92px + env(safe-area-inset-bottom)); z-index: 12; padding: var(--s2); min-width: 240px; box-shadow: var(--elev-2) }
    .more-menu a, .more-menu .out { display: flex; align-items: center; gap: var(--s4); height: 48px; padding: 0 var(--s4); border-radius: var(--r-m); color: var(--on-surface); font-weight: 500; border: 0; background: none; font-size: 14px; cursor: pointer; text-align: left }
    .more-menu .out { border-top: 1px solid var(--outline-variant); border-radius: 0 0 var(--r-m) var(--r-m); color: var(--on-surface-variant) }
    .more-menu a[aria-current="page"] { background: var(--secondary-container); color: var(--on-secondary-container) }
  }
</style>
