import { useCallback, useState } from 'react'
import { api, currentAdmin } from '../api'
import { AccessDialog, Badge, Dialog, ErrorNote, Field, Icon, Note, PageHead, Panel, RolesPanel } from '../components'
import { formatDate, plural } from '../format'
import { useAction, useApi } from '../hooks'

export default function Admins() {
  const { data: admins, error: loadError, reload: reloadAdmins } = useApi('/api/admin/users', { topics: ['admins'] })
  const { data: roles, error: rolesError, reload: reloadRoles } = useApi('/api/admin/roles', { topics: ['admins'] })
  const { data: permissions } = useApi('/api/admin/roles/permissions')
  const { data: self } = useApi('/api/admin/me', { topics: ['admins'] })
  // a role change shows in the accounts that have it, and the other way round
  const reload = useCallback(() => {
    reloadAdmins()
    reloadRoles()
  }, [reloadAdmins, reloadRoles])
  const [creating, setCreating] = useState(false)
  const [passwordFor, setPasswordFor] = useState(null)
  const [accessFor, setAccessFor] = useState(null)
  const [saved, setSaved] = useState(null)
  const { run, busy, message, error } = useAction(reload)
  const me = currentAdmin()
  const ready = admins && roles && permissions && self

  function toggle(admin) {
    const verb = admin.enabled ? 'Disable' : 'Enable'
    if (admin.enabled && !window.confirm(`Disable ${admin.username}? They can't sign in again until re-enabled.`)) return
    run(async () => {
      await api(`/api/admin/users/${admin.id}`, { method: 'PATCH', body: { enabled: !admin.enabled } })
      return `${verb}d ${admin.username}.`
    })
  }

  function remove(admin) {
    if (!window.confirm(`Delete ${admin.username}? This can't be undone.`)) return
    run(async () => {
      await api(`/api/admin/users/${admin.id}`, { method: 'DELETE' })
      return `Deleted ${admin.username}.`
    })
  }

  return (
    <div className="page">
      <PageHead
        actions={
          !creating &&
          roles && (
            <button type="button" className="button button-primary" onClick={() => setCreating(true)}>
              <Icon name="plus" />
              Add admin
            </button>
          )
        }
      >
        <h1>Admins</h1>
        <p className="muted">What each admin can do comes from their roles, plus any exceptions of their own.</p>
      </PageHead>

      {creating && (
        <CreateForm
          roles={roles.filter((r) => r.assignable)}
          onCancel={() => setCreating(false)}
          onCreate={async (username, password, roleId) => {
            const ok = await run(async () => {
              await api('/api/admin/users', { method: 'POST', body: { username, password, roleIds: [roleId] } })
              return `Added ${username}. They can sign in now.`
            })
            if (ok) setCreating(false)
          }}
          busy={busy}
        />
      )}

      <Note>{message || saved}</Note>
      <ErrorNote>{error || loadError || rolesError}</ErrorNote>

      {ready && (
        <Panel>
          <table className="table table-cards admin-table">
            <thead>
              <tr>
                <th>Admin</th>
                <th>Roles</th>
                <th>Permissions</th>
                <th>Sign-in</th>
                <th className="hide-sm">Added</th>
                <th>
                  <span className="visually-hidden">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {byRank(admins, roles).map((a) => (
                <tr key={a.id}>
                  <td>
                    <span className="cell-title">
                      {a.username}
                      {a.username === me && <span className="tag">You</span>}
                    </span>
                  </td>
                  <td data-label="Roles">
                    <span className="role-tags">
                      {a.roles.map((r) => (
                        <span key={r.id} className="tag">
                          {r.name}
                        </span>
                      ))}
                      {a.roles.length === 0 && <span className="muted">No role</span>}
                    </span>
                  </td>
                  <td data-label="Permissions">
                    <span>
                      {a.permissions.length === permissions.length ? 'All' : `${a.permissions.length} of ${permissions.length}`}
                      {exceptions(a, roles) > 0 && <span className="cell-sub">{plural(exceptions(a, roles), 'exception')}</span>}
                    </span>
                  </td>
                  <td data-label="Sign-in">
                    <Badge tone={a.enabled ? 'good' : 'none'}>{a.enabled ? 'Allowed' : 'Disabled'}</Badge>
                  </td>
                  <td data-label="Added" className="hide-sm muted">{formatDate(a.createdAt)}</td>
                  <td className="actions">
                    <div className="row-actions">
                      {a.manageable && (
                        <button
                          type="button"
                          className="button"
                          disabled={busy}
                          onClick={() => {
                            setSaved(null)
                            setAccessFor(a)
                          }}
                        >
                          <Icon name="edit" />
                          Edit access
                        </button>
                      )}
                      {(a.manageable || a.username === me) && (
                        <IconAction icon="key" label={`Change password for ${a.username}`} disabled={busy} onClick={() => setPasswordFor(a)} />
                      )}
                      {a.manageable && (
                        <>
                          <IconAction
                            icon={a.enabled ? 'bans' : 'check'}
                            label={`${a.enabled ? 'Disable' : 'Enable'} ${a.username}`}
                            disabled={busy}
                            onClick={() => toggle(a)}
                          />
                          <IconAction icon="trash" label={`Delete ${a.username}`} danger disabled={busy} onClick={() => remove(a)} />
                        </>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </Panel>
      )}

      {ready && <RolesPanel roles={roles} admins={admins} permissions={permissions} mine={self.permissions} onChanged={reload} />}

      {accessFor && (
        <AccessDialog
          admin={accessFor}
          roles={roles}
          permissions={permissions}
          mine={self.permissions}
          onClose={() => setAccessFor(null)}
          onSaved={(text) => {
            setAccessFor(null)
            setSaved(text)
            reload()
          }}
        />
      )}

      {passwordFor && (
        <PasswordDialog
          admin={passwordFor}
          isMe={passwordFor.username === me}
          onClose={() => setPasswordFor(null)}
          onSave={async (password) => {
            const ok = await run(async () => {
              await api(`/api/admin/users/${passwordFor.id}`, { method: 'PATCH', body: { password } })
              return `Changed the password for ${passwordFor.username}.`
            })
            if (ok) setPasswordFor(null)
          }}
          busy={busy}
        />
      )}
    </div>
  )
}

/** Highest ranked first, as the roles below are listed, then by name. No role ranks last. */
function byRank(admins, roles) {
  const rank = (admin) => {
    const at = roles.findIndex((role) => admin.roles.some((r) => r.id === role.id))
    return at < 0 ? roles.length : at
  }
  return [...admins].sort((a, b) => rank(a) - rank(b) || a.username.localeCompare(b.username))
}

function IconAction({ icon, label, danger, ...props }) {
  return (
    <button type="button" className={`button${danger ? ' button-danger' : ''}`} title={label} aria-label={label} {...props}>
      <Icon name={icon} />
    </button>
  )
}

/** How many exceptions count: an Owner's are kept, in case they stop being one, but do nothing. */
function exceptions(admin, roles) {
  const owner = admin.roles.some((r) => roles.find((role) => role.id === r.id)?.owner)
  return owner ? 0 : Object.keys(admin.overrides).length
}

function CreateForm({ roles, onCreate, onCancel, busy }) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [roleId, setRoleId] = useState('')
  return (
    <Panel
      as="form"
      pad
      className="form"
      onSubmit={(e) => {
        e.preventDefault()
        onCreate(username, password, Number(roleId))
      }}
    >
      <h2>Add an admin</h2>
      <div className="form-row">
        <Field label="Username">
          <input
            value={username}
            onChange={(e) => setUsername(e.target.value)}
            pattern="[a-zA-Z0-9_\-]{3,64}"
            title="3 to 64 letters, numbers, _ and -"
            autoComplete="off"
            required
            autoFocus
          />
        </Field>
        <Field label="Password" hint="At least 8 characters. Share it with them privately.">
          <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} minLength={8} autoComplete="new-password" required />
        </Field>
        <Field label="Role" hint="More roles and exceptions can be added afterwards.">
          <select value={roleId} onChange={(e) => setRoleId(e.target.value)} required>
            <option value="" disabled>
              Pick a role
            </option>
            {roles.map((r) => (
              <option key={r.id} value={r.id}>
                {r.name}
              </option>
            ))}
          </select>
        </Field>
      </div>
      <div className="form-actions">
        <button type="submit" className="button button-primary" disabled={busy}>
          Add admin
        </button>
        <button type="button" className="button" onClick={onCancel}>
          Cancel
        </button>
      </div>
    </Panel>
  )
}

function PasswordDialog({ admin, isMe, onSave, onClose, busy }) {
  const [password, setPassword] = useState('')

  return (
    <Dialog onClose={onClose}>
      <form
        className="form"
        onSubmit={(e) => {
          e.preventDefault()
          onSave(password)
        }}
      >
        <h2>{isMe ? 'Change your password' : `Change password for ${admin.username}`}</h2>
        <Field label="New password" hint={`At least 8 characters.${isMe ? ' You stay signed in on this browser.' : ''}`}>
          <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} minLength={8} autoComplete="new-password" required autoFocus />
        </Field>
        <div className="form-actions">
          <button type="submit" className="button button-primary" disabled={busy}>
            Change password
          </button>
          <button type="button" className="button" onClick={onClose}>
            Cancel
          </button>
        </div>
      </form>
    </Dialog>
  )
}
