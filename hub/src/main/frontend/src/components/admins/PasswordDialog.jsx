import { useState } from 'react'
import { api } from '../../api'
import { useAction } from '../../hooks'
import { Dialog } from '../ui/Dialog'
import { ErrorNote } from '../ui/ErrorNote'
import { Field } from '../ui/Field'

/** Changes `admin`'s password, or with no `admin` the signed-in one's own, which needs no permission. */
export function PasswordDialog({ admin, onClose, onSaved }) {
  const [password, setPassword] = useState('')
  const { run, busy, error } = useAction()

  async function save(event) {
    event.preventDefault()
    const ok = await run(async () => {
      if (admin) await api(`/api/admin/users/${admin.id}`, { method: 'PATCH', body: { password } })
      else await api('/api/admin/me/password', { method: 'PUT', body: { password } })
      return null
    })
    if (ok) onSaved(admin ? `Changed the password for ${admin.username}.` : 'Changed your password.')
  }

  return (
    <Dialog onClose={onClose}>
      <form className="form" onSubmit={save}>
        <h2>{admin ? `Change password for ${admin.username}` : 'Change your password'}</h2>
        <Field label="New password" hint={`At least 8 characters.${admin ? '' : ' You stay signed in on this browser.'}`}>
          <input
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            minLength={8}
            maxLength={100}
            autoComplete="new-password"
            required
            autoFocus
          />
        </Field>
        <ErrorNote>{error}</ErrorNote>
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
