// GT6 rejects RegExp literals while converting JS to bytecode, even in dead code.
// Keep the shared phone protocol unchanged. Lower only the known Lite patterns
// and reject any new pattern until an equivalent string operation is provided.
const digits = '0123456789'
const lower = digits + 'abcdefghijklmnopqrstuvwxyz'
const ids = lower + 'ABCDEFGHIJKLMNOPQRSTUVWXYZ_-'
const hex = digits + 'abcdef'
const raw = String.raw
const rules = new Map([
  ['^[A-Za-z0-9_-]{3,48}$', ['chars', ids, 3, 48]],
  ['^[A-Za-z0-9_-]{6,32}$', ['chars', ids, 6, 32]],
  ['^[A-Za-z0-9._-]{4,80}$', ['chars', ids + '.', 4, 80]],
  ['^[0-9A-F]{64}$', ['chars', hex.toUpperCase(), 64, 64]],
  ['^[a-z0-9][a-z0-9-]{0,31}$', ['theme']],
  ['^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$', ['uuid']],
  ['^功能[1-4]$', ['button']],
  [raw`[，。！？,.!?；;：:\n]`, ['punct']],
  [raw`^(\d+)\.(\d+)\.(\d+)`, ['version']],
  [raw`^pcc_car_([A-Za-z0-9_-]{6,32})\.png$`, ['car']],
  [raw`^pcc_theme_([a-z0-9][a-z0-9-]{0,31})_v(\d+)_(day|night)\.png$`, ['file']]
])

// These functions are serialized into standalone ES5 scripts. No dynamic
// compilation, RegExp constructor or shared global state on the watch.
function gtChars(s, allowed, min, max) {
  if (s.length < min || s.length > max) return false
  for (var i = 0; i < s.length; i++) if (allowed.indexOf(s.charAt(i)) < 0) return false
  return true
}
function gtTheme(s) {
  return s.charAt(0) !== '-' && gtChars(s, '0123456789abcdefghijklmnopqrstuvwxyz-', 1, 32)
}
function gtMatch(value, kind, a, b, c) {
  var s = String(value), i, j, p, t
  if (kind === 'chars') return gtChars(s, a, b, c)
  if (kind === 'theme') return gtTheme(s)
  if (kind === 'button') return s.length === 3 && s.slice(0, 2) === '功能' && '1234'.indexOf(s.charAt(2)) >= 0
  if (kind === 'punct') {
    for (i = 0; i < s.length; i++) if ('，。！？,.!?；;：:\n'.indexOf(s.charAt(i)) >= 0) return true
    return false
  }
  if (kind === 'uuid') {
    p = s.split('-')
    if (p.length !== 5) return false
    for (i = 0; i < 5; i++) {
      j = [8, 4, 4, 4, 12][i]
      if (!gtChars(p[i], '0123456789abcdef', j, j)) return false
    }
    return true
  }
  for (i = 0; i < a.length; i++) {
    t = a[i]
    if (typeof t === 'string') {
      if (t.charAt(0) === '^' ? s === t.slice(1, -1) : s.indexOf(t) >= 0) return true
    } else {
      for (j = 0; j < t[0].length; j++) {
        var start = s.indexOf(t[0][j])
        while (start >= 0) {
          for (var k = start + t[0][j].length; k < s.length && '\n\r\u2028\u2029'.indexOf(s.charAt(k)) < 0; k++) {
            for (var m = 0; m < t[1].length; m++) if (s.indexOf(t[1][m], k) === k) return true
          }
          start = s.indexOf(t[0][j], start + 1)
        }
      }
    }
  }
  return false
}
function gtExec(value, kind) {
  var s = String(value), p, i, x
  if (kind === 'version') {
    p = s.split('.')
    if (p.length < 3 || !gtChars(p[0], '0123456789', 1, s.length) || !gtChars(p[1], '0123456789', 1, s.length)) return null
    for (i = 0; i < p[2].length && '0123456789'.indexOf(p[2].charAt(i)) >= 0; i++) {}
    x = p[2].slice(0, i)
    return i ? [p[0] + '.' + p[1] + '.' + x, p[0], p[1], x] : null
  }
  if (s.slice(-4) !== '.png') return null
  if (kind === 'car') {
    x = s.slice(8, -4)
    return s.slice(0, 8) === 'pcc_car_' && gtChars(x, '0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_-', 6, 32) ? [s, x] : null
  }
  p = s.slice(0, -4).split('_')
  return p.length === 5 && p[0] === 'pcc' && p[1] === 'theme' && gtTheme(p[2]) &&
    p[3].charAt(0) === 'v' && gtChars(p[3].slice(1), '0123456789', 1, s.length) &&
    (p[4] === 'day' || p[4] === 'night') ? [s, p[2], p[3].slice(1), p[4]] : null
}
function gtClean(s, mode) {
  var i, j, ch, out = '', space = false
  if (mode === 'prefix') {
    i = s.indexOf('·')
    if (i < 1 || s.slice(6, i).trim()) return s
    for (j = i + 1; j < s.length && !s.charAt(j).trim(); j++) {}
    return s.slice(j)
  }
  for (i = 0; i < s.length; i++) {
    ch = s.charAt(i)
    if (mode === 'hex') {
      if (ch !== ':' && ch !== '-' && ch.trim()) out += ch
    } else if (mode === 'space') {
      if (ch.trim()) { out += ch; space = false }
      else if (!space) { out += ' '; space = true }
    } else {
      for (j = 0; j < mode.length; j++) if (s.indexOf(mode[j], i) === i) break
      if (j === mode.length) out += ch
      else i += mode[j].length - 1
    }
  }
  return out
}
function gtAssign(target) {
  for (var i = 1; i < arguments.length; i++) {
    var src = arguments[i]
    if (src == null) continue
    var keys = Object.keys(src)
    for (var j = 0; j < keys.length; j++) {
      var key = keys[j]
      if (key !== '__proto__') target[key] = src[key]
    }
  }
  return target
}
function gtLength(s) {
  var count = 0
  for (var i = 0; i < s.length; i++) {
    var a = s.charCodeAt(i), b = s.charCodeAt(i + 1)
    if (a >= 55296 && a <= 56319 && b >= 56320 && b <= 57343) i++
    count++
  }
  return count
}
function gtFinite(n) { return typeof n === 'number' && isFinite(n) }

function alternatives(pattern) {
  const parts = []
  const word = /^[\u4e00-\u9fff]+$/
  for (const term of pattern.split(/\|(?![^()]*\))/)) {
    if (word.test(term) || /^\^[\u4e00-\u9fff]+\$$/.test(term)) parts.push(term)
    else if (term === '(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)') {
      parts.push([['车门','车窗','天窗','后备箱'], ['开启','打开','已开']])
    } else if (term === raw`(?:预计|剩余|还需|约|\d).*充满`) {
      parts.push([['预计','剩余','还需','约', ...digits], ['充满']])
    } else throw new Error('Unmapped GT pattern: ' + pattern)
  }
  return ['words', parts]
}

// Acorn comes from the same SDK loader as webpack. Work on expression ranges,
// never on comments, strings, division operators or the shared source files.
export function lowerGtScript(code, acorn) {
  const edits = []
  const helpers = new Set()
  const parse = src => acorn.parse(src, {ecmaVersion: 5})
  const text = n => code.slice(n.start, n.end)
  const edit = (n, replacement) => edits.push([n.start, n.end, replacement])
  function visit(n, parent) {
    if (!n || typeof n.type !== 'string') return
    if (n.type === 'Identifier' && n.name === 'RegExp') throw new Error('RegExp unavailable on GT')
    if (n.regex) {
      const {pattern, flags} = n.regex
      if (parent.type === 'CallExpression' && parent.callee.property?.name === 'replace') {
        const mode = new Map([
          [String(/\s+/g), 'space'], [String(/[:\-\s]/g), 'hex'],
          [String(/^[^·]{1,6}\s*·\s*/), 'prefix'],
          [String(/未充电|未插枪|已充满|充电完成|充电结束|补能完成/g), '未充电|未插枪|已充满|充电完成|充电结束|补能完成'.split('|')]
        ]).get(text(n))
        if (!mode || parent.arguments[1]?.value !== (mode === 'space' ? ' ' : '')) throw new Error('Unknown GT replace')
        helpers.add(gtClean)
        edit(parent, 'gtClean(' + text(parent.callee.object) + ',' + JSON.stringify(mode) + ')')
        return
      }
      if (flags) throw new Error('Unsupported GT flags')
      const args = rules.get(pattern) || alternatives(pattern)
      const exec = ['car','file','version'].includes(args[0])
      const fn = exec ? gtExec : gtMatch
      helpers.add(gtChars).add(gtTheme).add(fn)
      const body = fn.name + '(v,' + args.map(a => JSON.stringify(a)).join(',') + ')'
      edit(n, ' ({' + (exec ? 'exec' : 'test') + ':function(v){return ' + body + '}})')
      return
    }
    if (n.type === 'MemberExpression') {
      if (text(n) === 'Object.assign') { helpers.add(gtAssign); edit(n,'gtAssign') }
      if (text(n) === 'Number.isFinite') { helpers.add(gtFinite); edit(n,'gtFinite') }
      if (text(n) === 'Array.from') {
        if (code.slice(parent.end,parent.end+7) !== '.length') throw new Error('Unexpected Array.from')
        helpers.add(gtLength)
        edits.push([n.start,parent.end+7,'gtLength(' + text(parent.arguments[0]) + ')'])
      }
    }
    for (const child of Object.values(n)) {
      if (Array.isArray(child)) child.forEach(c => visit(c,n))
      else if (child && typeof child === 'object') visit(child,n)
    }
  }
  visit(parse(code))
  if (!edits.length) return code
  let end = code.length
  for (const [start, stop, replacement] of edits.sort((a,b) => b[0]-a[0])) {
    if (stop > end) throw new Error('Overlapping GT rewrites')
    code = code.slice(0,start) + replacement + code.slice(stop)
    end = start
  }
  // Keep the original script completion value for the Lite ViewModel loader.
  const result = [...helpers].map(f => f.toString()).join('\n') + '\n' + code
  assertGtScript(result, acorn)
  return result
}

export function assertGtScript(code, acorn) {
  for (const token of acorn.tokenizer(code, {ecmaVersion: 5})) {
    if (token.type.label === 'regexp' || token.value === 'RegExp') throw new Error('RegExp left in GT output')
  }
}
