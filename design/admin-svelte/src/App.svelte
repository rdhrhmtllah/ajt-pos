<script>
  import { onMount } from 'svelte'
  import Icon from './Icon.svelte'
  import Ringkasan from './Ringkasan.svelte'
  import Transaksi from './Transaksi.svelte'
  import Stok from './Stok.svelte'
  import Servis from './Servis.svelte'
  import Pelanggan from './Pelanggan.svelte'
  import Laporan from './Laporan.svelte'
  import Pengaturan from './Pengaturan.svelte'
  import { todaySales, makeSale, rp, hhmm, CLOSE, START } from './data.js'

  const NAV = [
    ['ringkasan', 'Ringkasan', 'dashboard'], ['transaksi', 'Transaksi', 'receipt'], ['stok', 'Stok', 'inventory'],
    ['servis', 'Servis', 'build'], ['pelanggan', 'Pelanggan', 'people'], ['laporan', 'Laporan', 'report'], ['pengaturan', 'Pengaturan', 'settings'],
  ]
  const parse = () => {
    const [path, query = ''] = location.hash.slice(1).split('?')
    const [route = 'ringkasan', id = ''] = path.split('/')
    return { route: NAV.some((n) => n[0] === route) ? route : 'ringkasan', id: decodeURIComponent(id), q: Object.fromEntries(new URLSearchParams(query)) }
  }
  let loc = $state(parse())
  let sales = $state(todaySales)
  let clock = $state(START)
  let lastSync = $state((START - todaySales[0].minute) * 60)
  let fresh = $state(0)
  let running = $state(true)
  let dark = $state(new URLSearchParams(location.search).get('tema') === 'gelap')
  let more = $state(false)
  let last = $state({ who: todaySales[0].op, text: `mencatat penjualan ${rp(todaySales[0].total)}` })
  const others = [
    { who: 'Dedi', text: 'memakai suku cadang Flyback TV untuk servis' },
    { who: 'Rina', text: 'mencatat barang masuk MCB 10A 10 pcs' },
    { who: 'Dedi', text: 'menerima servis kipas angin dari Bu Lina' },
  ]

  $effect(() => { document.documentElement.dataset.theme = dark ? 'gelap' : 'terang' })
  onMount(() => {
    const onKey = (e) => { if (e.key === 'Escape') more = false }
    addEventListener('keydown', onKey)
    const onHash = () => { loc = parse(); more = false; window.scrollTo(0, 0) }
    addEventListener('hashchange', onHash)
    const tick = setInterval(() => (lastSync += 1), 1000)
    let t
    const next = () => (t = setTimeout(() => {
      if (running && clock < CLOSE - 10) {
        clock += 3 + Math.floor(Math.random() * 7)
        const o = Math.random() < 0.2 ? others.shift() : null
        if (o) last = o
        else { const s = makeSale(clock); sales = [s, ...sales]; fresh = s.id; last = { who: s.op, text: `mencatat penjualan ${rp(s.total)}` } }
        lastSync = 0
      }
      next()
    }, 7000 + Math.random() * 5000))
    next()
    return () => { removeEventListener('keydown', onKey); removeEventListener('hashchange', onHash); clearInterval(tick); clearTimeout(t) }
  })
  const ago = (s) => (s < 5 ? 'baru saja' : s < 60 ? `${s} detik lalu` : `${Math.floor(s / 60)} menit lalu`)
  const today = $derived.by(() => {
    const t = { sales: 0, profit: 0, count: sales.length, discount: 0, service: 300000 }
    for (const s of sales) { t.sales += s.total; t.profit += s.profit; t.discount += s.discount }
    return t
  })
  const title = $derived(NAV.find((n) => n[0] === loc.route)[1])
</script>

<div class="app">
  <nav class="nav" aria-label="Menu utama">
    <div class="brand">
      <span class="mark" aria-hidden="true">AJT</span>
      <span class="name"><b>AJT Elektronik</b><small>Lubuklinggau</small></span>
    </div>
    {#each NAV as [k, label, icon], i}
      <a href="#{k}" class="item" class:extra={i >= 4} aria-current={loc.route === k ? 'page' : undefined}>
        <span class="ind"><Icon name={icon} /></span><span class="lbl">{label}</span>
      </a>
    {/each}
    <button class="item more" aria-expanded={more} aria-current={NAV.slice(4).some((n) => n[0] === loc.route) ? 'page' : undefined} onclick={() => (more = !more)}>
      <span class="ind"><Icon name="more" /></span><span class="lbl">Lainnya</span>
    </button>
    <div class="foot" title="HP kasir terhubung, kiriman terakhir {ago(lastSync)}" role="status" aria-label="HP kasir terhubung, kiriman terakhir {ago(lastSync)}">
      <span class="dot" class:fresh={lastSync < 4}></span>
      <span><b>HP kasir terhubung</b><small>kiriman terakhir {ago(lastSync)}</small></span>
    </div>
  </nav>

  {#if more}
    <div class="more-scrim" onclick={() => (more = false)} role="presentation"></div>
    <nav class="more-menu card" aria-label="Menu lainnya">
      {#each NAV.slice(4) as [k, label, icon]}
        <a href="#{k}" aria-current={loc.route === k ? 'page' : undefined}><Icon name={icon} />{label}</a>
      {/each}
    </nav>
  {/if}

  <div class="main">
    <header class="top">
      <h1 class="t-headline">{title}</h1>
      <div class="activity" aria-live="polite" title="Aktivitas terakhir dari HP kasir: {last.who} {last.text}, {ago(lastSync)}">
        <span class="dot" class:fresh={lastSync < 4} aria-hidden="true"></span>
        <span class="txt"><b>{last.who}</b> {last.text}</span><span class="muted when">{ago(lastSync)}</span>
      </div>
      <button class="icon-btn" onclick={() => (dark = !dark)} aria-label={dark ? 'Pakai tema terang' : 'Pakai tema gelap'} title={dark ? 'Tema terang' : 'Tema gelap'}><Icon name={dark ? 'light' : 'dark'} /></button>
    </header>

    <main>
      {#key loc.route}
        {#if loc.route === 'ringkasan'}<Ringkasan {sales} {today} {clock} {fresh} {running} ontoggle={() => (running = !running)} />
        {:else if loc.route === 'transaksi'}<Transaksi {sales} id={loc.id} q={loc.q} />
        {:else if loc.route === 'stok'}<Stok id={loc.id} q={loc.q} />
        {:else if loc.route === 'servis'}<Servis id={loc.id} q={loc.q} />
        {:else if loc.route === 'pelanggan'}<Pelanggan id={loc.id} />
        {:else if loc.route === 'laporan'}<Laporan {today} />
        {:else}<Pengaturan tab={loc.id} />{/if}
      {/key}
    </main>
    <footer class="note">Contoh tampilan dengan data rekaan. Angka dan nama bukan data toko. Jam contoh {hhmm(clock)} WIB.</footer>
  </div>
</div>

<style>
  .app { min-height: 100vh; display: grid; grid-template-columns: 264px minmax(0, 1fr) }
  /* Laptop: navigation drawer */
  .nav { position: sticky; top: 0; height: 100vh; display: flex; flex-direction: column; gap: 2px; padding: var(--s3); background: var(--sc-low); border-right: 1px solid var(--outline-variant); z-index: 10 }
  .brand { display: flex; align-items: center; gap: var(--s3); padding: var(--s2) var(--s3) var(--s4) }
  .mark { width: 40px; height: 40px; border-radius: var(--r-m); background: var(--primary); color: var(--on-primary); display: grid; place-items: center; font-weight: 700; font-size: 13px; letter-spacing: .02em; flex: none }
  .name b { display: block; font-size: 15px; line-height: 20px; font-weight: 600 }
  .name small { font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .item { display: flex; align-items: center; gap: var(--s3); height: 48px; padding: 0 var(--s4); border-radius: var(--r-full); color: var(--on-surface-variant); font-size: 14px; font-weight: 500; border: 0; background: none; cursor: pointer; transition: background var(--dur) var(--ease) }
  .item:hover { background: color-mix(in srgb, var(--on-surface) 6%, transparent) }
  .item[aria-current="page"] { background: var(--secondary-container); color: var(--on-secondary-container); font-weight: 600 }
  .item .ind { display: grid; place-items: center }
  .item.more { display: none }
  .foot { margin-top: auto; display: flex; align-items: flex-start; gap: var(--s3); padding: var(--s3); border-top: 1px solid var(--outline-variant); font-size: 13px; line-height: 18px }
  .foot b { display: block; font-weight: 500 } .foot small { color: var(--on-surface-variant); font-size: 12px }
  .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--success); flex: none; margin-top: 6px; transition: box-shadow .6s var(--ease) }
  .dot.fresh { box-shadow: 0 0 0 4px color-mix(in srgb, var(--success) 25%, transparent) }

  .main { min-width: 0; display: flex; flex-direction: column }
  .top { position: sticky; top: 0; z-index: 5; display: flex; align-items: center; gap: var(--s4); height: 72px; padding: 0 var(--s6); background: color-mix(in srgb, var(--bg) 92%, transparent); backdrop-filter: blur(8px) }
  .top h1 { flex: 1; min-width: 0 }
  .activity { display: flex; align-items: center; gap: var(--s2); max-width: 46ch; height: 36px; padding: 0 var(--s3); border-radius: var(--r-full); background: var(--surface); border: 1px solid var(--outline-variant); font-size: 13px; white-space: nowrap; min-width: 0 }
  .activity .dot { margin-top: 0 }
  .activity .txt { overflow: hidden; text-overflow: ellipsis; min-width: 0 }
  .activity b { font-weight: 600 }
  .when { flex: none } .when::before { content: '·'; margin-right: 6px }
  main { padding: 0 var(--s6) var(--s5); max-width: 1440px; width: 100%; flex: 1 }
  .note { padding: var(--s3) var(--s6) var(--s5); font-size: 12px; line-height: 16px; color: var(--on-surface-variant) }
  .more-scrim, .more-menu { display: none }

  /* Tablet: navigation rail */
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
    .top { padding: 0 var(--s5) } main { padding: 0 var(--s5) var(--s5) } .note { padding: var(--s3) var(--s5) var(--s5) }
    .activity { max-width: 38ch }
  }
  @media (max-width: 839px) { .activity .txt { display: none } .activity .when::before { content: none } }

  /* HP: top app bar + navigation bar */
  @media (max-width: 599px) {
    .app { grid-template-columns: minmax(0, 1fr) }
    .nav { position: fixed; inset: auto 0 0 0; top: auto; height: auto; flex-direction: row; justify-content: space-around; padding: var(--s2) 0 calc(var(--s3) + env(safe-area-inset-bottom)); border-right: 0; border-top: 1px solid var(--outline-variant); background: var(--sc) }
    .brand, .foot, .item.extra { display: none }
    .item, .item.more { display: flex; width: auto; flex: 1; padding: 0 }
    .item .ind { width: 64px }
    .top { height: 64px; padding: 0 var(--s2) 0 var(--s4) }
    .top h1 { font-size: 22px; line-height: 28px }
    main { padding: 0 var(--s4) 112px } .note { display: none }
    .more-scrim { display: block; position: fixed; inset: 0; z-index: 11 }
    .more-menu { display: grid; border: 0; position: fixed; right: var(--s3); bottom: calc(92px + env(safe-area-inset-bottom)); z-index: 12; padding: var(--s2); min-width: 220px; box-shadow: var(--elev-2) }
    .more-menu a { display: flex; align-items: center; gap: var(--s4); height: 48px; padding: 0 var(--s4); border-radius: var(--r-m); color: var(--on-surface); font-weight: 500 }
    .more-menu a[aria-current="page"] { background: var(--secondary-container); color: var(--on-secondary-container) }
  }
</style>
