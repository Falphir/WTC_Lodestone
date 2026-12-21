import { useEffect, useState } from 'react'
import { api } from '../../api'
import { formatDateTime } from '../../format'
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
 * While maintenance is on, or set to start: when it starts or ends, what players are told, and (with
 * `servers.power`) Change and End (Cancel, before it starts). `note` is one more line about it, such as
 * the network's maintenance covering it as well.
 */
export function MaintenanceNotice({ subject, path, current, warning, note, onChanged }) {
  const canPower = useCan()('servers.power')
  const [editing, setEditing] = useState(false)
  const { run, busy, error } = useAction(onChanged)
  // the hub sends nothing when a planned start arrives, so reload then to go from "starts" to "is in"
  const startsAt = current?.upcoming ? current.since : null
  useEffect(() => {
    if (!startsAt) return
    const id = setTimeout(onChanged, Math.max(0, new Date(startsAt) - Date.now()) + 1000)
    return () => clearTimeout(id)
  }, [startsAt, onChanged])
  if (!current) return null

  const ends = current.until ? `Ends by itself ${formatDateTime(current.until)}.` : 'On until someone ends it.'
  return (
    <section className="maintenance-notice" aria-label="Maintenance">
      <Icon name="maintenance" />
      <div>
        {current.upcoming ? (
          <>
            <strong>
              {capitalize(subject)} goes into maintenance <RelativeTime value={current.since} />
            </strong>
            <small className="muted">Players online get a countdown in chat. {ends}</small>
          </>
        ) : (
          <>
            <strong>{capitalize(subject)} is in maintenance</strong>
            <small className="muted">
              Started <RelativeTime value={current.since} />. {ends} Only ops can join.
            </small>
          </>
        )}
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
            {current.upcoming ? 'Cancel maintenance' : 'End maintenance'}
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

const MINUTE = 60_000
const HOUR = 60 * MINUTE
const STARTS = [0, 1, 5, 10, 15, 30, 60].map((m) => m * MINUTE)
const LASTS = [5, 10, 15, 30].map((m) => m * MINUTE).concat([1, 2, 4, 8, 12, 24, 48].map((h) => h * HOUR))
const span = (ms) => (ms < HOUR ? `${ms / MINUTE} min` : `${ms / HOUR} h`)

/**
 * Starts maintenance, now or a few minutes ahead, or with `current` changes it. Times are picked as
 * durations: it starts in X, and ends Y after it starts. An edit keeps the planned times unless changed.
 */
function MaintenanceDialog({ subject, path, current, warning, onClose, onSaved }) {
  const { run, busy, error } = useAction(onSaved)
  const [message, setMessage] = useState(current?.message ?? '')
  // 'keep' holds what's already planned; otherwise a number of milliseconds, or '' for "never" on the end
  const [startsIn, setStartsIn] = useState(current?.upcoming ? 'keep' : '0')
  const [lasts, setLasts] = useState(current?.until ? 'keep' : '')
  const running = current && !current.upcoming

  async function save(e) {
    e.preventDefault()
    const ok = await run(async () => {
      const start = running ? Date.now() : startsIn === 'keep' ? new Date(current.since).getTime() : Date.now() + Number(startsIn)
      const until = lasts === 'keep' ? current.until : lasts ? new Date(start + Number(lasts)).toISOString() : null
      const body = { message: message.trim() || null, startsAt: running ? null : new Date(start).toISOString(), until }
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
          Only ops can join. Anyone else is kicked when it starts, after a countdown in chat if it starts later. The status reads
          Maintenance, and the server list says so: with the MOTD marked for maintenance on the Configuration page, or a built-in
          one if none is.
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
        {!running && (
          <Field label="Starts">
            <select value={startsIn} onChange={(e) => setStartsIn(e.target.value)}>
              {current?.upcoming && <option value="keep">As planned, {formatDateTime(current.since)}</option>}
              {STARTS.map((ms) => (
                <option key={ms} value={ms}>
                  {ms ? `In ${span(ms)}` : 'Now'}
                </option>
              ))}
            </select>
          </Field>
        )}
        <Field label="Ends" hint={running ? 'Counted from now.' : 'Counted from the start.'}>
          <select value={lasts} onChange={(e) => setLasts(e.target.value)}>
            {current?.until && <option value="keep">As planned, {formatDateTime(current.until)}</option>}
            <option value="">When someone ends it</option>
            {LASTS.map((ms) => (
              <option key={ms} value={ms}>
                After {span(ms)}
              </option>
            ))}
          </select>
        </Field>
        <ErrorNote>{error}</ErrorNote>
        <div className="form-actions">
          <button type="submit" className="button button-primary" disabled={busy}>
            {current ? 'Save' : startsIn === '0' ? 'Start maintenance' : 'Schedule maintenance'}
          </button>
          <button type="button" className="button" onClick={onClose} disabled={busy}>
            Cancel
          </button>
        </div>
      </form>
    </Dialog>
  )
}
