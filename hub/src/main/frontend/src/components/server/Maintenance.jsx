import { useState } from 'react'
import { api } from '../../api'
import { formatDateTime, toLocalInput } from '../../format'
import { useAction, useCan } from '../../hooks'
import { Dialog } from '../ui/Dialog'
import { ErrorNote } from '../ui/ErrorNote'
import { Field } from '../ui/Field'
import { Icon } from '../ui/Icon'
import { MinecraftText } from '../ui/MinecraftText'
import { RelativeTime } from '../ui/RelativeTime'

// Maintenance for one server (path /api/admin/servers/{id}/maintenance) or the network (/api/admin/maintenance).
// `subject` names it in a sentence: a server's name, or "the network". `warning` is why some of it won't
// apply (a mod build that can't turn players away), shown wherever it's turned on or described.

const capitalize = (text) => text.charAt(0).toUpperCase() + text.slice(1)

/** The header button that starts maintenance. Hidden without `servers.power`. */
export function MaintenanceButton({ subject, path, warning, onChanged }) {
  const canPower = useCan()('servers.power')
  const [open, setOpen] = useState(false)
  if (!canPower) return null
  return (
    <>
      <button type="button" className="button" onClick={() => setOpen(true)}>
        <Icon name="maintenance" />
        Maintenance
      </button>
      {open && <MaintenanceDialog subject={subject} path={path} warning={warning} onClose={() => setOpen(false)} onSaved={onChanged} />}
    </>
  )
}

/**
 * While maintenance is on: when it ends, what players are told, and (with `servers.power`) Change and End.
 * `note` is one more line about it, such as the network's maintenance covering it as well.
 */
export function MaintenanceNotice({ subject, path, current, warning, note, onChanged }) {
  const canPower = useCan()('servers.power')
  const [editing, setEditing] = useState(false)
  const { run, busy, error } = useAction(onChanged)
  if (!current) return null

  return (
    <section className="maintenance-notice" aria-label="Maintenance">
      <Icon name="maintenance" />
      <div>
        <strong>{capitalize(subject)} is in maintenance</strong>
        <small className="muted">
          Started <RelativeTime value={current.since} />.{' '}
          {current.until ? `Ends by itself ${formatDateTime(current.until)}.` : 'On until someone ends it.'} Only ops can join.
        </small>
        {current.message && <MinecraftText text={current.message} />}
        {note && <small className="muted">{note}</small>}
        {warning && <small className="muted">{warning}</small>}
        <ErrorNote>{error}</ErrorNote>
      </div>
      {canPower && (
        <div className="button-row">
          <button type="button" className="button" onClick={() => setEditing(true)}>
            <Icon name="edit" />
            Change
          </button>
          <button
            type="button"
            className="button"
            disabled={busy}
            onClick={() => run(async () => (await api(path, { method: 'DELETE' }), null))}
          >
            End maintenance
          </button>
        </div>
      )}
      {editing && (
        <MaintenanceDialog
          subject={subject}
          path={path}
          current={current}
          warning={warning}
          onClose={() => setEditing(false)}
          onSaved={onChanged}
        />
      )}
    </section>
  )
}

/** Starts maintenance, or with `current` changes its message and end time. */
function MaintenanceDialog({ subject, path, current, warning, onClose, onSaved }) {
  const { run, busy, error } = useAction(onSaved)
  const [message, setMessage] = useState(current?.message ?? '')
  const [until, setUntil] = useState(current?.until ? toLocalInput(current.until) : '')

  async function save(e) {
    e.preventDefault()
    const ok = await run(async () => {
      const body = { message: message.trim() || null, until: until ? new Date(until).toISOString() : null }
      await api(path, { method: 'PUT', body })
      return null
    })
    if (ok) onClose()
  }

  return (
    <Dialog onClose={onClose}>
      <form className="form" onSubmit={save}>
        <h2>{current ? `Change ${subject}'s maintenance` : `Put ${subject} into maintenance`}</h2>
        <p className="muted">
          Only ops can join. Anyone else is kicked within a minute. The status reads Maintenance, and the server list says so: with
          the MOTD marked for maintenance on the Configuration page, or a built-in one if none is.
        </p>
        {warning && <p className="muted">{warning}</p>}
        <Field
          label="Message"
          hint="Optional. Players who aren't ops see '{server} is under maintenance', then this, then when it's back. & codes add colour."
        >
          <textarea
            rows={3}
            maxLength={500}
            value={message}
            placeholder="Moving to a new machine."
            onChange={(e) => setMessage(e.target.value)}
          />
        </Field>
        <Field label="Ends" hint="Optional. It ends by itself at this time; leave it empty to end it by hand.">
          <input type="datetime-local" value={until} min={toLocalInput()} onChange={(e) => setUntil(e.target.value)} />
        </Field>
        <ErrorNote>{error}</ErrorNote>
        <div className="form-actions">
          <button type="submit" className="button button-primary" disabled={busy}>
            {current ? 'Save' : 'Start maintenance'}
          </button>
          <button type="button" className="button" onClick={onClose} disabled={busy}>
            Cancel
          </button>
        </div>
      </form>
    </Dialog>
  )
}
