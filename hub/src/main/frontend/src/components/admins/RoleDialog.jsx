import { useState } from 'react'
import { api } from '../../api'
import { useAction } from '../../hooks'
import { Dialog } from '../ui/Dialog'
import { ErrorNote } from '../ui/ErrorNote'
import { Field } from '../ui/Field'

/** Adds a role, or edits one: its name and what it allows. `role` is null when adding. */
export function RoleDialog({ role, permissions, mine, onClose, onSaved }) {
  const [name, setName] = useState(role?.name ?? '')
  const [allowed, setAllowed] = useState(role?.permissions ?? [])
  const { run, busy, error } = useAction()

  function toggle(key) {
    setAllowed((keys) => (keys.includes(key) ? keys.filter((other) => other !== key) : [...keys, key]))
  }

  async function save(event) {
    event.preventDefault()
    const body = { name: name.trim(), permissions: allowed }
    const ok = await run(async () => {
      if (role) await api(`/api/admin/roles/${role.id}`, { method: 'PUT', body })
      else await api('/api/admin/roles', { method: 'POST', body })
      return null
    })
    if (ok) onSaved()
  }

  return (
    <Dialog onClose={onClose} className="dialog-wizard">
      <div className="wizard-head">
        <h2>{role ? `Edit ${role.name}` : 'New role'}</h2>
      </div>
      <form className="wizard-form" onSubmit={save}>
        <div className="wizard-body">
          <Field label="Name" hint={role ? 'Changes apply right away to everyone with this role.' : 'It starts at the bottom. Move it up from the list.'}>
            <input value={name} onChange={(e) => setName(e.target.value)} maxLength={64} required autoFocus />
          </Field>
          <fieldset className="check-list">
            <legend>Permissions</legend>
            {permissions.map(({ key, description }) => {
              // taking one away is fine, giving one you don't have isn't
              const locked = !mine.includes(key) && !role?.permissions.includes(key)
              return (
                <label key={key} className="check-field">
                  <input type="checkbox" checked={allowed.includes(key)} disabled={locked} onChange={() => toggle(key)} />
                  {description}
                  {locked && <small className="muted">You don't have this one</small>}
                </label>
              )
            })}
          </fieldset>
          <ErrorNote>{error}</ErrorNote>
        </div>
        <div className="wizard-foot">
          <button type="button" className="button" onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className="button button-primary" disabled={busy || !name.trim()}>
            {role ? 'Save role' : 'Add role'}
          </button>
        </div>
      </form>
    </Dialog>
  )
}
