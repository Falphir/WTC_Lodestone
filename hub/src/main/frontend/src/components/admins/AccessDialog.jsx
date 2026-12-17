import { useState } from 'react'
import { api } from '../../api'
import { useAction } from '../../hooks'
import { Badge } from '../ui/Badge'
import { Dialog } from '../ui/Dialog'
import { ErrorNote } from '../ui/ErrorNote'

/**
 * What one admin can do: their roles, and the exceptions to what those give. Each permission shows the
 * outcome as it's being picked, since a role and an exception can pull opposite ways. `mine` is the
 * signed-in admin's own permissions: the hub refuses to give one you don't have.
 */
export function AccessDialog({ admin, roles, permissions, mine, onClose, onSaved }) {
  const [roleIds, setRoleIds] = useState(() => admin.roles.map((r) => r.id))
  const [overrides, setOverrides] = useState(admin.overrides)
  const { run, busy, error } = useAction()

  const picked = roles.filter((r) => roleIds.includes(r.id))
  const owner = picked.some((r) => r.owner)

  function toggleRole(id) {
    setRoleIds((ids) => (ids.includes(id) ? ids.filter((other) => other !== id) : [...ids, id]))
  }

  function setOverride(key, value) {
    setOverrides((current) => {
      const next = { ...current }
      if (value === '') delete next[key]
      else next[key] = value === 'allow'
      return next
    })
  }

  async function save(event) {
    event.preventDefault()
    const ok = await run(async () => {
      await api(`/api/admin/users/${admin.id}`, { method: 'PATCH', body: { roleIds, overrides } })
      return `Changed what ${admin.username} can do.`
    })
    if (ok) onSaved(`Changed what ${admin.username} can do. It applies right away.`)
  }

  return (
    <Dialog onClose={onClose} className="dialog-wizard">
      <div className="wizard-head">
        <h2>Access for {admin.username}</h2>
      </div>
      <form className="wizard-form" onSubmit={save}>
        <div className="wizard-body">
          <fieldset className="check-list">
            <legend>Roles</legend>
            {roles.map((role) => (
              <label key={role.id} className="check-field">
                <input
                  type="checkbox"
                  checked={roleIds.includes(role.id)}
                  disabled={!role.assignable}
                  onChange={() => toggleRole(role.id)}
                />
                {role.name}
                {!role.assignable && <small className="muted">Not ranked below you</small>}
              </label>
            ))}
          </fieldset>

          {owner ? (
            <p className="muted">Owners can do everything. Exceptions don't apply to them.</p>
          ) : (
            <section>
              <h3 className="list-label">Permissions</h3>
              <ul className="permission-list">
                {permissions.map(({ key, description }) => {
                  const fromRoles = picked.some((r) => r.permissions.includes(key))
                  const allowed = overrides[key] ?? fromRoles
                  const value = key in overrides ? (overrides[key] ? 'allow' : 'deny') : ''
                  return (
                    <li key={key}>
                      <Badge tone={allowed ? 'good' : 'none'}>
                        <span className="visually-hidden">{allowed ? 'Can: ' : "Can't: "}</span>
                        {description}
                      </Badge>
                      <select
                        aria-label={description}
                        value={value}
                        data-exception={value !== '' || undefined}
                        onChange={(e) => setOverride(key, e.target.value)}
                      >
                        <option value="">From roles ({fromRoles ? 'yes' : 'no'})</option>
                        <option value="allow" disabled={!mine.includes(key) && admin.overrides[key] !== true}>
                          Always allow{mine.includes(key) ? '' : " (you don't have it)"}
                        </option>
                        <option value="deny">Never allow</option>
                      </select>
                    </li>
                  )
                })}
              </ul>
            </section>
          )}
          <ErrorNote>{error}</ErrorNote>
        </div>
        <div className="wizard-foot">
          <button type="button" className="button" onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className="button button-primary" disabled={busy}>
            Save access
          </button>
        </div>
      </form>
    </Dialog>
  )
}
