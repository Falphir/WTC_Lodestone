// Moving between pages without reloading. Links stay plain <a href="/servers">: followLink, which
// App.jsx puts on the document, catches the click.

/** Opens a dashboard page, e.g. '/servers/genesis'. `replace` leaves no history entry to go Back to. */
export function navigate(path, { replace = false } = {}) {
  if (replace) window.history.replaceState(null, '', path)
  else if (path !== window.location.pathname) window.history.pushState(null, '', path)
  // the browser only fires this for Back and Forward; useRoute listens to the one event for both
  window.dispatchEvent(new PopStateEvent('popstate'))
}

/** A click handler for the whole document. Anything but a plain click on one of our own links is the browser's. */
export function followLink(event) {
  const link = event.target.closest?.('a[href]')
  if (!link || link.target || link.hasAttribute('download') || link.origin !== window.location.origin) return
  if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
  event.preventDefault()
  navigate(link.pathname)
}

/** '#/servers/genesis', how addresses looked before, -> '/servers/genesis'. Null for anything else. */
export function fromOldHash(hash) {
  return hash.startsWith('#/') ? `/${hash.replace(/^#\/+/, '')}` : null
}

/** Moves an old bookmark to its new address. */
export function forwardOldHash() {
  const path = fromOldHash(window.location.hash)
  if (path) navigate(path, { replace: true })
}
