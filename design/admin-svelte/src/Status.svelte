<script>
  // Keadaan muat bersama: kerangka saat memuat, kotak galat dengan tombol coba lagi.
  import Icon from './Icon.svelte'
  let { error = '', onretry, rows = 6 } = $props()
</script>
{#if error}
  <div class="err card" role="alert">
    <span class="ic"><Icon name="error" size={20} /></span>
    <div><b>Data tidak bisa dimuat</b><p>{error}</p></div>
    {#if onretry}<button class="btn tonal" onclick={onretry}><Icon name="sync" />Coba lagi</button>{/if}
  </div>
{:else}
  <div class="sk" aria-busy="true" aria-label="Memuat data">
    <div class="sk-row">{#each [0, 1, 2, 3] as _}<span class="sk-tile"></span>{/each}</div>
    <div class="sk-list card">{#each Array(rows) as _}<span class="sk-line"></span>{/each}</div>
  </div>
{/if}
<style>
  .err { display: flex; align-items: center; gap: var(--s4); padding: var(--s4) var(--s5); flex-wrap: wrap }
  .err div { flex: 1; min-width: 200px } .err b { font-weight: 600 } .err p { color: var(--on-surface-variant); font-size: 14px; margin-top: 2px }
  .ic { width: 36px; height: 36px; border-radius: var(--r-s); background: var(--danger-c); color: var(--on-danger-c); display: grid; place-items: center; flex: none }
  .sk-row { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--s4); margin-bottom: var(--s4) }
  .sk-tile { height: 104px; border-radius: var(--r-l) }
  .sk-list { padding: var(--s3) var(--s5); display: grid; gap: var(--s3) }
  .sk-line { height: 36px; border-radius: var(--r-s) }
  .sk-tile, .sk-line { background: linear-gradient(90deg, var(--sc) 0%, var(--sc-high) 50%, var(--sc) 100%); background-size: 200% 100%; animation: shimmer 1.4s linear infinite }
  @keyframes shimmer { from { background-position: 100% 0 } to { background-position: -100% 0 } }
  @media (max-width: 839px) { .sk-row { grid-template-columns: 1fr 1fr } }
</style>
