<script>
  // Logo AJT dari brand pack, dipakai apa adanya (bentuk dan proporsi tetap).
  // full = logo lengkap (warna mengikuti tema: versi utama di terang, versi gelap di gelap).
  // mark = ikon AJT di kotak hijau tua (sama dengan favicon), untuk tempat kecil.
  import { LOGO_VIEWBOX, LOGO_PATHS, MARK_VIEWBOX, MARK_PATHS } from './logo-paths.js'
  let { variant = 'full', label = 'AJT Servis Elektronik', class: cls = '' } = $props()
</script>

{#if variant === 'full'}
  <svg class="logo {cls}" viewBox={LOGO_VIEWBOX} role="img" aria-label={label}>
    {#each LOGO_PATHS as p}<path fill="var({p.fill})" fill-rule={p.evenodd ? 'evenodd' : undefined} d={p.d} />{/each}
  </svg>
{:else}
  <svg class="mark {cls}" viewBox="0 0 64 64" aria-hidden="true">
    <rect width="64" height="64" rx="10" fill="var(--logo-mark-bg)" />
    <svg x="3.2" y="22" width="57.6" height="19.9" viewBox={MARK_VIEWBOX}>
      {#each MARK_PATHS as p}<path fill="var({p.fill})" fill-rule={p.evenodd ? 'evenodd' : undefined} d={p.d} />{/each}
    </svg>
  </svg>
{/if}

<style>
  svg { display: block; flex: none }
</style>
