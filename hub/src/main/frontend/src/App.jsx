import { lazy, Suspense, useEffect, useRef, useState } from 'react'
import './App.css'
import { getToken, setSignedOutHandler } from './api'
import { BrandLogo, EmptyState, ErrorNote, Icon, PasswordDialog, SidebarNav, Skeleton } from './components'
import { MeContext, useApi, useLiveStatus, useRoute, useTheme } from './hooks'
import { PAGES } from './nav'
import { navigate } from './navigate'
import { notify, useNotification } from './notify'
import SignIn from './pages/SignIn'

// One chunk per page, so a page only downloads what it draws -- recharts (most of the bundle)
// follows Overview and ServerDetail and is never fetched for the whitelist, admins or sign-in.
// SignIn stays eager: it's the first screen, and splitting it would only delay the password box.
const Admins = lazy(() => import('./pages/Admins'))
const Applications = lazy(() => import('./pages/Applications'))
const Bans = lazy(() => import('./pages/Bans'))
const Configuration = lazy(() => import('./pages/Configuration'))
const History = lazy(() => import('./pages/History'))
const Overview = lazy(() => import('./pages/Overview'))
const ServerDetail = lazy(() => import('./pages/ServerDetail'))
const Servers = lazy(() => import('./pages/Servers'))
const Whitelist = lazy(() => import('./pages/Whitelist'))

// Shown while a page's chunk is in flight: a heading and two panels' worth of space, which is the
// shape every page here takes. `.page` is a 20px-gap flex column, so these space themselves.
function PageSkeleton() {
  return (
    <div className="page" aria-busy="true">
      <Skeleton width="14rem" height={30} />
      <Skeleton height={132} radius={10} />
      <Skeleton height={260} radius={10} />
    </div>
  )
}

function App() {
  const [signedIn, setSignedIn] = useState(() => getToken() !== null)
  const [theme, setTheme] = useTheme()

  useEffect(() => setSignedOutHandler(() => setSignedIn(false)), [])

  if (!signedIn) return <SignIn onSignedIn={() => setSignedIn(true)} />
  return <Shell theme={theme} setTheme={setTheme} />
}

/** Everything behind sign-in. Its own component so signing out drops the account's permissions with it. */
function Shell({ theme, setTheme }) {
  // a change to the account or its roles shows here without signing in again
  const { data: me, error } = useApi('/api/admin/me', { topics: ['admins'], refreshMs: 60_000 })
  const [menuOpen, setMenuOpen] = useState(false)
  const [changingPassword, setChangingPassword] = useState(false)
  const route = useRoute()
  const live = useLiveStatus()
  const drawer = useRef(null)
  const lastOpened = useRef('/')
  const notification = useNotification()

  const [asked = '', id, tab] = route
  const pages = PAGES.filter((p) => me?.permissions.includes(p.permission))
  // the dashboard's front page is the first one this admin can open, which isn't always Overview
  const section = asked === '' && pages.length > 0 ? pages[0].path : asked
  const wanted = PAGES.find((p) => p.path === section) ?? PAGES[0]
  const allowed = pages.includes(wanted)
  const denied = pages.length > 0 && !allowed
  const here = `/${route.map(encodeURIComponent).join('/')}`

  // A page they can't open sends them back to the last one they could, or to the front page if that's
  // the very page they just lost. Replaced, so the browser's Back doesn't lead into it again.
  useEffect(() => {
    if (allowed) lastOpened.current = here
    if (!denied) return
    notify("You don't have permission to access this section.")
    navigate(lastOpened.current === here ? '/' : lastOpened.current, { replace: true })
  }, [allowed, denied, here])

  // Close the mobile drawer on navigation (link click, or back/forward).
  useEffect(() => {
    const onNavigate = () => setMenuOpen(false)
    window.addEventListener('popstate', onNavigate)
    return () => window.removeEventListener('popstate', onNavigate)
  }, [])

  // The dialog stays mounted at all times (never conditionally rendered) so its CSS open/close
  // transition -- see .nav-drawer -- actually gets to play instead of the node being yanked out
  // mid-animation; this effect just keeps it in sync with menuOpen via the imperative DOM API.
  useEffect(() => {
    const dialog = drawer.current
    if (!dialog) return
    if (menuOpen && !dialog.open) dialog.showModal()
    if (!menuOpen && dialog.open) dialog.close()
  }, [menuOpen])

  function changePassword() {
    setMenuOpen(false)
    setChangingPassword(true)
  }

  let page
  if (!me) page = error ? <ErrorNote>{error}</ErrorNote> : <PageSkeleton />
  else if (pages.length === 0)
    page = <EmptyState title="Nothing to open yet">Your account can't do anything yet. Ask an admin ranked above you to give it a role.</EmptyState>
  else if (denied) page = <PageSkeleton /> // on the way back, see the effect above
  else if (section === 'servers' && id) page = <ServerDetail key={id} id={id} tab={tab} />
  else if (section === 'servers') page = <Servers />
  else if (section === 'whitelist') page = <Whitelist />
  else if (section === 'bans') page = <Bans />
  else if (section === 'applications') page = <Applications id={id} />
  else if (section === 'admins') page = <Admins />
  else if (section === 'config') page = <Configuration />
  else if (section === 'history') page = <History />
  else page = <Overview />

  return (
    <div className="shell">
      <aside className="sidebar">
        <SidebarNav pages={pages} section={section} live={live} theme={theme} setTheme={setTheme} onChangePassword={changePassword} />
      </aside>

      <header className="mobile-bar">
        <a href="/" className="brand">
          <BrandLogo />
        </a>
        <button type="button" className="icon-button" onClick={() => setMenuOpen(true)} aria-label="Open menu" aria-haspopup="true">
          <Icon name="menu" />
        </button>
      </header>

      <dialog
        ref={drawer}
        className="nav-drawer"
        onClose={() => setMenuOpen(false)}
        onClick={(e) => {
          if (e.target === e.currentTarget) drawer.current.close()
        }}
      >
        <SidebarNav
          pages={pages}
          section={section}
          live={live}
          theme={theme}
          setTheme={setTheme}
          onChangePassword={changePassword}
          onClose={() => setMenuOpen(false)}
        />
      </dialog>

      <p className="notification" role="status" data-tone={notification.tone}>
        {notification.text}
      </p>

      <main className="main">
        <MeContext value={me}>
          <Suspense fallback={<PageSkeleton />}>{page}</Suspense>
        </MeContext>
      </main>

      {changingPassword && (
        <PasswordDialog
          onClose={() => setChangingPassword(false)}
          onSaved={(text) => {
            setChangingPassword(false)
            notify(text, 'good')
          }}
        />
      )}
    </div>
  )
}

export default App
