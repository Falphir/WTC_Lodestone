// Every page in the sidebar, in order, with the permission that opens it. The hub enforces the same
// ones on the endpoints each page reads; this only keeps the dashboard from offering a dead end.
export const PAGES = [
  { path: '', label: 'Overview', icon: 'overview', permission: 'servers.view' },
  { path: 'servers', label: 'Servers', icon: 'servers', permission: 'servers.view' },
  { path: 'whitelist', label: 'Whitelist', icon: 'whitelist', permission: 'whitelist.manage' },
  { path: 'bans', label: 'Bans', icon: 'bans', permission: 'bans.manage' },
  { path: 'applications', label: 'Applications', icon: 'applications', permission: 'applications.review' },
  { path: 'admins', label: 'Admins', icon: 'admins', permission: 'admins.manage' },
  { path: 'history', label: 'History', icon: 'history', permission: 'audit.view' },
  { path: 'config', label: 'Configuration', icon: 'settings', permission: 'motd.manage' },
]
