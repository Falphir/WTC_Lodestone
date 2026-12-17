import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.jsx'
import { followLink, forwardOldHash } from './navigate'

forwardOldHash()
window.addEventListener('hashchange', forwardOldHash) // an old link pasted into an open tab
document.addEventListener('click', followLink)

createRoot(document.getElementById('root')).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
