import { useSyncExternalStore } from 'react'

// One short message over whatever page is open, for something that isn't about that page's own
// forms (those use Note/ErrorNote). A new message replaces the one showing.
const SHOWN_MS = 5000
const NOTHING = { text: '', tone: 'error' }
let current = NOTHING
let timer = null
const listeners = new Set()

function set(next) {
  current = next
  listeners.forEach((listener) => listener())
}

/** `tone` is 'error' or 'good'. */
export function notify(text, tone = 'error') {
  clearTimeout(timer)
  timer = setTimeout(() => set(NOTHING), SHOWN_MS)
  set({ text, tone })
}

function subscribe(listener) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function useNotification() {
  return useSyncExternalStore(subscribe, () => current)
}
