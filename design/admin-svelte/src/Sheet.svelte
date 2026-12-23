<script>
  // Satu pola detail untuk semua halaman: side sheet di layar >= 840px, bottom sheet di HP/tablet kecil.
  import { fly, fade } from 'svelte/transition'
  import Icon from './Icon.svelte'
  let { title, subtitle = '', onclose, children } = $props()
  const mq = matchMedia('(min-width: 840px)')
  let wide = $state(mq.matches)
  let closeBtn = $state()
  $effect(() => {
    const opener = document.activeElement
    closeBtn?.focus()
    const on = () => (wide = mq.matches)
    mq.addEventListener('change', on)
    return () => { mq.removeEventListener('change', on); opener?.focus?.() }
  })
  const key = (e) => e.key === 'Escape' && onclose()
</script>
<svelte:window onkeydown={key} />
<div class="scrim" transition:fade={{ duration: 150 }} onclick={onclose} role="presentation"></div>
<div class="sheet" class:wide role="dialog" aria-modal="true" aria-label={title} transition:fly={wide ? { x: 48, duration: 250, easing: (t) => 1 - Math.pow(1 - t, 3) } : { y: 80, duration: 250, easing: (t) => 1 - Math.pow(1 - t, 3) }}>
  {#if !wide}<span class="handle" aria-hidden="true"></span>{/if}
  <header>
    <div><h2>{title}</h2>{#if subtitle}<p>{subtitle}</p>{/if}</div>
    <button class="icon-btn" bind:this={closeBtn} onclick={onclose} aria-label="Tutup"><Icon name="close" /></button>
  </header>
  <div class="body">{@render children()}</div>
</div>
<style>
  .scrim { position: fixed; inset: 0; background: var(--scrim); z-index: 40 }
  .sheet { position: fixed; z-index: 41; background: var(--surface); display: flex; flex-direction: column; left: 0; right: 0; bottom: 0; max-height: 88vh; border-radius: var(--r-xl) var(--r-xl) 0 0; box-shadow: var(--elev-2) }
  .sheet.wide { left: auto; top: 0; width: min(440px, 100vw); max-height: none; border-radius: var(--r-l) 0 0 var(--r-l) }
  .handle { width: 32px; height: 4px; border-radius: 2px; background: var(--outline); opacity: .4; margin: 12px auto 0 }
  header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--s3); padding: var(--s4) var(--s4) var(--s3) var(--s5) }
  h2 { font-size: 20px; line-height: 28px; font-weight: 600 }
  header p { font-size: 13px; line-height: 18px; color: var(--on-surface-variant); margin-top: 2px }
  .body { overflow-y: auto; padding: 0 var(--s5) var(--s6); overscroll-behavior: contain }
</style>
