import test from 'node:test'
import assert from 'node:assert/strict'
import { availableViews } from '../src/navigation.js'
test('platform reviewer can review community applications', () => {
  assert.deepEqual(availableViews('PLATFORM_ADMIN', []).map(view => view.id), ['platform'])
})
test('community administration requires a server-granted community', () => {
  assert.deepEqual(availableViews('RESIDENT', []).map(view => view.id), ['onboarding'])
  assert.deepEqual(availableViews('RESIDENT', [{id:7}]).map(view => view.id), ['dashboard','announcements','logs','members','roles','activities','rules','claims','adjustments','rewards','orders','onboarding'])
})
