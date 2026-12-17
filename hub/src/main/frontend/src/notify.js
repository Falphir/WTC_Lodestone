import { useSyncExternalStore } from 'react'

// One short message over whatever page is open, for something that isn't about that page's own
// forms (those use Note/ErrorNote). A new message replaces the one showing.
const SHOWN_MS = 5000
let text = ''
let timer = null
const listeners = new Set()

function set(next) {
  text = next
  listeners.forEach((listener) => listener())
}

export function notify(message) {
  clearTimeout(timer)
  timer = setTimeout(() => set(''), SHOWN_MS)
  set(message)
}

function subscribe(listener) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function useNotification() {
  return useSyncExternalStore(subscribe, () => text)
}
