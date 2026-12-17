import { useRef, useState } from 'react'
import { api } from '../../api'
import { plural } from '../../format'
import { useAction } from '../../hooks'
import { ConfirmDialog } from '../ui/ConfirmDialog'
import { ErrorNote } from '../ui/ErrorNote'
import { Icon } from '../ui/Icon'
import { Panel } from '../ui/Panel'
import { RoleDialog } from './RoleDialog'

/** `list` with the item at `from` moved to `to`. */
function moved(list, from, to) {
  const next = [...list]
  next.splice(to, 0, ...next.splice(from, 1))
  return next
}

/** Where a row dragged `dy` pixels lands: it passes a neighbour once its leading edge crosses their middle. */
function landing({ from, rows }, dy) {
  const top = rows[from].top + dy
  const bottom = top + rows[from].height
  return rows.filter((row, i) => i !== from && row.top + row.height / 2 < (i < from ? top : bottom)).length
}

/**
 * The roles, highest rank first. The hub says which ones the signed-in admin may change (`manageable`):
 * the ones ranked below their own, which is also all they can reorder. A role moves by dragging its
 * handle, or with the arrow keys on it. Pointer events rather than HTML drag and drop, which touch
 * screens don't fire.
 */
export function RolesPanel({ roles, admins, permissions, mine, onChanged }) {
  // null: closed; {}: adding; a role: editing it
  const [editing, setEditing] = useState(null)
  const [deleting, setDeleting] = useState(null)
  const { run, busy, error, setError } = useAction(onChanged)

  const list = useRef(null)
  // the row being dragged: { from, to, dy, startY, rows: where each movable row sat when it started }
  const [drag, setDrag] = useState(null)
  // the order just dropped, shown until the hub's own arrives in a new `roles`
  const [dropped, setDropped] = useState(null)
  const [announcement, setAnnouncement] = useState('')

  const fixed = roles.filter((r) => !r.manageable)
  const movable = dropped?.over === roles ? dropped.order : roles.filter((r) => r.manageable)
  const holders = (role) => admins.filter((a) => a.roles.some((r) => r.id === role.id)).length

  async function move(from, to) {
    if (busy || to === from || to < 0 || to >= movable.length) return
    const order = moved(movable, from, to)
    setDropped({ over: roles, order })
    const ok = await run(async () => {
      await api('/api/admin/roles/order', { method: 'PUT', body: { ids: order.map((r) => r.id) } })
      return null
    })
    if (ok) setAnnouncement(`${movable[from].name} is now number ${fixed.length + to + 1} of ${roles.length}`)
    else setDropped(null)
  }

  function startDrag(event, from) {
    if (busy || event.button !== 0) return
    event.currentTarget.setPointerCapture(event.pointerId)
    const rows = [...list.current.querySelectorAll('[data-movable]')].map((row) => ({ top: row.offsetTop, height: row.offsetHeight }))
    setDrag({ from, to: from, dy: 0, startY: event.pageY, rows })
  }

  function dragTo(event) {
    if (!drag) return
    const { from, startY, rows } = drag
    const last = rows.at(-1)
    const highest = rows[0].top - rows[from].top
    const lowest = last.top + last.height - rows[from].top - rows[from].height
    const dy = Math.min(lowest, Math.max(highest, event.pageY - startY))
    setDrag({ ...drag, dy, to: landing(drag, dy) })
  }

  function drop() {
    if (!drag) return
    setDrag(null)
    move(drag.from, drag.to)
  }

  function onHandleKey(event, at) {
    if (event.key === 'Escape') setDrag(null)
    if (drag || (event.key !== 'ArrowUp' && event.key !== 'ArrowDown')) return
    event.preventDefault() // or the page scrolls
    move(at, event.key === 'ArrowUp' ? at - 1 : at + 1)
  }

  /** How far a row is from its place while one is dragged: with the pointer, or out of its way. */
  function offset(at) {
    if (!drag || at < 0) return 0
    const { from, to, dy, rows } = drag
    if (at === from) return dy
    if (at > from && at <= to) return -rows[from].height
    if (at < from && at >= to) return rows[from].height
    return 0
  }

  async function remove() {
    const ok = await run(async () => {
      await api(`/api/admin/roles/${deleting.id}`, { method: 'DELETE' })
      return null
    })
    if (ok) setDeleting(null)
  }

  return (
    <section>
      <div className="section-head">
        <h2 className="section-label">Roles</h2>
        <button type="button" className="button" onClick={() => setEditing({})}>
          <Icon name="plus" />
          New role
        </button>
      </div>
      <p className="muted section-note">
        Highest first. An admin manages only the admins and roles ranked below their own.
        {movable.length > 1 && ' Drag a role to change its rank.'}
      </p>
      <ErrorNote>{!deleting && error}</ErrorNote>

      <p className="visually-hidden" aria-live="polite">
        {announcement}
      </p>

      <Panel>
        <div ref={list} className="role-list" data-dragging={drag ? true : undefined}>
          {[...fixed, ...movable].map((role) => {
            const at = movable.indexOf(role)
            return (
              <div
                key={role.id}
                className="manage-row role-row"
                data-movable={role.manageable || undefined}
                data-dragged={(drag && drag.from === at) || undefined}
                style={drag ? { transform: `translateY(${offset(at)}px)` } : undefined}
              >
                {role.manageable && movable.length > 1 && (
                  <button
                    type="button"
                    className="icon-button drag-handle"
                    aria-label={`Move ${role.name}: drag, or press the up and down arrow keys`}
                    onPointerDown={(e) => startDrag(e, at)}
                    onPointerMove={dragTo}
                    onPointerUp={drop}
                    onPointerCancel={() => setDrag(null)}
                    onKeyDown={(e) => onHandleKey(e, at)}
                  >
                    <Icon name="drag" size={22} />
                  </button>
                )}
                <div className="role-name">
                  <strong>{role.name}</strong>
                  <small className="muted">
                    {role.owner ? 'Can do everything' : `${role.permissions.length} of ${permissions.length} permissions`}
                    {', '}
                    {holders(role) ? plural(holders(role), 'admin') : 'nobody has it'}
                  </small>
                </div>
                {role.manageable && (
                  <div className="button-row">
                    <button type="button" className="button" onClick={() => setEditing(role)}>
                      <Icon name="edit" />
                      Edit
                    </button>
                    <button
                      type="button"
                      className="button button-danger"
                      disabled={busy}
                      onClick={() => {
                        setError(null)
                        setDeleting(role)
                      }}
                    >
                      <Icon name="trash" />
                      <span className="visually-hidden">Delete {role.name}</span>
                    </button>
                  </div>
                )}
              </div>
            )
          })}
        </div>
      </Panel>

      {editing && (
        <RoleDialog
          role={editing.id ? editing : null}
          permissions={permissions}
          mine={mine}
          onClose={() => setEditing(null)}
          onSaved={() => {
            setEditing(null)
            onChanged()
          }}
        />
      )}

      {deleting && (
        <ConfirmDialog
          title="Delete role?"
          confirmLabel="Delete role"
          danger
          busy={busy || holders(deleting) > 0}
          error={error}
          onCancel={() => setDeleting(null)}
          onConfirm={remove}
        >
          {holders(deleting) > 0
            ? `${plural(holders(deleting), 'admin')} still ${holders(deleting) === 1 ? 'has' : 'have'} ${deleting.name}. Take it away from them first.`
            : `Delete ${deleting.name}? Nobody has it.`}
        </ConfirmDialog>
      )}
    </section>
  )
}
