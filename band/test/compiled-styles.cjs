const { readFileSync } = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')

const bundles = {
  full: 'build/pages/garage',
  rect: 'build-lite/pages/garage',
  round: 'build-lite/pages/round'
}

// aiot merges repeated selectors at their first position. Inspect the table sent to the watch.
function compiledStyles(variant) {
  const source = readFileSync(path.join(__dirname, '..', bundles[variant], 'index.js'), 'utf8')
    .trim().replace(/^export default /, '')
  const runtime = { aiot: {}, $translateStyle$: v => v, $app_require$: () => ({}) }
  const exports = {}
  vm.runInNewContext('(' + source + ')', runtime)(runtime, runtime, runtime, exports, null)
  const component = {}
  exports.entry(component)
  const rules = component.default.style
  const bySingleClass = new Map()
  const position = new Map()
  const allClasses = new Set()
  for (const [index, [selectors, props]] of rules.entries()) {
    for (const chain of selectors) {
      for (let i = 0; i < chain.length; i += 2) {
        if (chain[i] === 0 && typeof chain[i + 1] === 'string') allClasses.add(chain[i + 1])
      }
      if (chain.length === 2 && chain[0] === 0) {
        const name = chain[1]
        position.set(name, index)
        bySingleClass.set(name, { ...bySingleClass.get(name), ...props })
      }
    }
  }
  return { bySingleClass, position, allClasses }
}

module.exports = { compiledStyles }
