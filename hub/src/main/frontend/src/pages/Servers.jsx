import { useState } from 'react'
import { api } from '../api'
import {
  Badge,
  CreateServerDialog,
  EmptyState,
  ErrorNote,
  Field,
  Icon,
  ListingFields,
  Note,
  PageHead,
  Panel,
  RelativeTime,
  StatusBadge,
  TokenNotice,
} from '../components'
import { formatDate, statusOf, whitelistSync } from '../format'
import { useAction, useApi, useCan } from '../hooks'

export default function Servers() {
  const { data: servers, error, reload } = useApi('/api/admin/servers', { refreshMs: 60_000, topics: ['servers'] })
  const [registering, setRegistering] = useState(false)
  const [registered, setRegistered] = useState(null)
  const canCreate = useCan()('servers.create')
  const { data: panel } = useApi(canCreate ? '/api/admin/pufferpanel' : null)
  const [creating, setCreating] = useState(false)
  const [created, setCreated] = useState(null)

  return (
    <div className="page">
      <PageHead
        actions={
          canCreate &&
          !registering && (
            <div className="button-row">
              {panel?.configured && (
                <button
                  type="button"
                  className="button button-primary"
                  onClick={() => {
                    setCreating(true)
                    setCreated(null)
                  }}
                >
                  <Icon name="plus" />
                  New server
                </button>
              )}
              <button
                type="button"
                className={panel?.configured ? 'button' : 'button button-primary'}
                onClick={() => {
                  setRegistering(true)
                  setRegistered(null)
                }}
              >
                <Icon name="plus" />
                Register server
              </button>
            </div>
          )
        }
      >
        <h1>Servers</h1>
        <p className="muted">
          Each server runs the WTC Lodestone mod with its own token.{!canCreate && " You don't have permission to add one."}
        </p>
      </PageHead>

      {registered && (
        <TokenNotice title={`${registered.name} is registered`} server={registered} onDone={() => setRegistered(null)} />
      )}

      {created && (
        <>
          <TokenNotice
            title={`${created.name} is created`}
            server={{ id: created.hubId, name: created.name, token: created.token }}
            onDone={() => setCreated(null)}
          />
          <Note>
            {created.modpackPending ? (
              <>
                Its mod config already has this token. The modpack's server files are being added now, and the install
                runs after them: <a href={`#/servers/${encodeURIComponent(created.hubId)}`}>its page</a> shows how that's
                going.
              </>
            ) : (
              <>
                Its mod config already has this token. Upload the modpack's server files in PufferPanel, then start it
                from its page here.
              </>
            )}
          </Note>
          {created.warnings.length > 0 && <ErrorNote>{created.warnings.join(' ')}</ErrorNote>}
        </>
      )}

      {creating && (
        <CreateServerDialog
          onClose={() => setCreating(false)}
          onCreated={(result) => {
            setCreating(false)
            setCreated(result)
            reload()
          }}
        />
      )}

      {registering && (
        <RegisterForm
          onCancel={() => setRegistering(false)}
          onRegistered={(server) => {
            setRegistering(false)
            setRegistered(server)
            reload()
          }}
        />
      )}

      <ErrorNote>{error}</ErrorNote>

      {servers?.length === 0 && !registering && (
        <EmptyState title="No servers yet">
          {canCreate ? 'Register your first server to get the token its mod needs.' : 'An admin who can add servers needs to register the first one.'}
        </EmptyState>
      )}

      {servers?.length > 0 && (
        <Panel>
          <table className="table">
            <thead>
              <tr>
                <th>Server</th>
                <th>Status</th>
                <th className="hide-sm">Whitelist</th>
                <th className="hide-md">Mod</th>
                <th className="hide-md">Registered</th>
                <th>Last heartbeat</th>
              </tr>
            </thead>
            <tbody>
              {[...servers]
                .sort((a, b) => a.name.localeCompare(b.name))
                .map((s) => (
                  <tr key={s.id} className="row-link">
                    <td>
                      <a href={`#/servers/${encodeURIComponent(s.id)}`} className="row-anchor cell-server">
                        {s.listing.iconUrl && <img src={s.listing.iconUrl} alt="" className="server-icon" />}
                        <span>
                          <span className="cell-title">{s.name}</span>
                          <span className="cell-sub mono">{s.id}</span>
                        </span>
                      </a>
                    </td>
                    <td>
                      <StatusBadge status={statusOf(s)} />
                    </td>
                    <td className="hide-sm">
                      <WhitelistBadge server={s} />
                    </td>
                    <td className="hide-md muted mono">{s.mod.version ?? '–'}</td>
                    <td className="hide-md muted">{formatDate(s.createdAt)}</td>
                    <td className="muted"><RelativeTime value={s.lastSeen} /></td>
                  </tr>
                ))}
            </tbody>
          </table>
        </Panel>
      )}

    </div>
  )
}

function WhitelistBadge({ server }) {
  const sync = whitelistSync(server)
  return (
    <Badge tone={sync.tone} title={sync.detail}>
      {sync.label}
    </Badge>
  )
}

function RegisterForm({ onCancel, onRegistered }) {
  const [id, setId] = useState('')
  const [name, setName] = useState('')
  const [listing, setListing] = useState({})
  const { run, busy, error } = useAction()

  function submit(event) {
    event.preventDefault()
    run(async () => {
      const body = { ...listing, id, name: name.trim() }
      onRegistered(await api('/api/admin/servers', { method: 'POST', body }))
      return null
    })
  }

  return (
    <Panel as="form" pad className="form" onSubmit={submit}>
      <h2>Register a server</h2>
      <div className="form-row">
        <Field label="Display name">
          <input value={name} onChange={(e) => setName(e.target.value)} placeholder="WTC Genesis" maxLength={100} required autoFocus />
        </Field>
        <Field label="Server ID" hint="Goes in the mod config as serverId. Lowercase letters, numbers, _ and -.">
          <input
            className="mono"
            value={id}
            onChange={(e) => setId(e.target.value.toLowerCase())}
            placeholder="genesis"
            pattern="[a-z0-9_\-]{1,64}"
            title="Lowercase letters, numbers, _ and - only"
            maxLength={64}
            required
          />
        </Field>
      </div>

      <h3>What players see</h3>
      <p className="muted">
        All optional, and editable later. Nobody sees any of it until you publish the server from its page.
      </p>
      <ListingFields values={listing} onChange={(key, value) => setListing((l) => ({ ...l, [key]: value }))} />

      <ErrorNote>{error}</ErrorNote>
      <div className="form-actions">
        <button type="submit" className="button button-primary" disabled={busy}>
          {busy ? 'Registering…' : 'Register server'}
        </button>
        <button type="button" className="button" onClick={onCancel}>
          Cancel
        </button>
      </div>
    </Panel>
  )
}
