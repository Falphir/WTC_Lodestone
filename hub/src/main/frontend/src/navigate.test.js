import assert from 'node:assert/strict'
import { test } from 'node:test'
import { fromOldHash } from './navigate.js'

test('an old # address maps to the new one, and never to another site', () => {
  assert.equal(fromOldHash('#/servers/genesis/manage'), '/servers/genesis/manage')
  assert.equal(fromOldHash('#/'), '/')
  assert.equal(fromOldHash('#//evil.example'), '/evil.example')
  assert.equal(fromOldHash(''), null)
  assert.equal(fromOldHash('#section'), null)
})
