import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { finishGtViewModel } from '../../../scripts/lib/gt-view-model.mjs'

test('GT device dial handles simulated phone replies, layout and control guards', () => {
  const runner = fileURLToPath(new URL('../gt-device/verify.cjs', import.meta.url))
  execFileSync(process.execPath, [runner], { stdio: 'inherit' })
})

test('ACE receives the module result even when minification drops both IIFE returns', () => {
  const script = '!function(){var def={styleSheet:{classSelectors:{}},render:function(){},onInit:function(){return getApp()}};new ViewModel(def)}();'
  const host = { ViewModel: function(def) { return def }, $app: {}, _c: (tag, props, kids) => ({tag, props, kids}) }
  assert.equal(vm.runInNewContext(script,host), true)
  for (const [i, name] of ['index','session','loader','home','settings'].entries()) {
    const model = vm.runInNewContext(finishGtViewModel(script, 'pages/'+name+'/'+name+'.js'),host)
    assert.equal(model.onInit(), host.$app)
    assert.equal(typeof model.render,'function')
    if (i < 3) assert.equal(model.render().kids[0].props.attrs.value(), '腕上车控  '+(i+1)+'/3')
  }
  assert.throws(() => finishGtViewModel('true', 'app.js'), /constructor/)
  assert.throws(() => finishGtViewModel(script + script, 'app.js'), /constructor/)
})
