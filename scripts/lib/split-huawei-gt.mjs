// Pure Node.js (zero external npm dependencies) bundle splitter and stager for
// HarmonyOS Lite Wearable (`huawei/watch-lite`, WATCH GT 3–7 / FIT / Ultimate).
//
// Why this exists:
// On physical WATCH GT6 firmware (`openharmony/bundlemanager_bundle_framework_lite`
// `GtBundleInstaller::TransformJsToBc` -> `third_party_jerryscript/jerry-core/api/generate-bytecode.c`),
// the watch walks every `.js` file under `assets/js/MainAbility` at install time and compiles
// each `.js` to a JerryScript `.bc` snapshot on-device under `--mem-heap=48 --profile=es5.1`
// with two hard C buffer limits (violating either fails install with Error 34
// `ERR_APPEXECFWK_INSTALL_FAILED_TRANSFORM_BC_FILE_ERROR = 34`):
//   1. `INPUTJS_BUFFER_SIZE  = 32 * 1024` (32,768 B max per compiled `.js` file)
//   2. `SNAPSHOT_BUFFER_SIZE = 24 * 1024` (24,576 B max per generated `.bc` snapshot)
//
// Because ACELite has no runtime local-JS `require()` (`RequireModule` only exposes
// `requireNative("system.*")`) and `JSAbilityImpl::DeliverCreate` unconditionally launches
// `"/"` -> `"pages/index/index"`, we deterministically partition the runtime and UI across
// 6 self-contained bundles (`app.js` + 3 lightweight `#091119` cold-start bootstrap pages
// `index` -> `session` -> `loader` + 2 UI pages `home` and `settings`), keeping every
// compiled `.js` <= 21 KB (hard gate <= 26 KB) and every `.bc` snapshot <= 19 KB (< 24 KB).

import fs from 'node:fs'
import path from 'node:path'

export const GT_FIRMWARE_INPUTJS_LIMIT_BYTES = 32 * 1024
export const GT_FIRMWARE_SNAPSHOT_LIMIT_BYTES = 24 * 1024
export const GT_COMPILED_JS_BUDGET_BYTES = 26 * 1024

export const GT_EXPECTED_COMPILED_BUNDLES = [
  'app.js',
  'pages/index/index.js',
  'pages/session/session.js',
  'pages/loader/loader.js',
  'pages/home/home.js',
  'pages/settings/settings.js'
]

const SHORT_ALPHABET = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ'

function shortKey(index) {
  if (index < SHORT_ALPHABET.length) return SHORT_ALPHABET[index]
  return (
    SHORT_ALPHABET[index % SHORT_ALPHABET.length] +
    String(Math.floor(index / SHORT_ALPHABET.length))
  )
}

const REGEX_PRECEDING_KEYWORDS = new Set([
  'return', 'typeof', 'void', 'in', 'of', 'throw', 'case', 'else', 'delete', 'new', 'yield', 'await'
])

const REGEX_PRECEDING_PUNCTS = new Set([
  '(', ',', '=', ':', '[', '!', '&', '|', '?', '{', '}', ';', '+', '-', '*', '/', '%', '<', '>',
  '===', '!==', '==', '!=', '<=', '>=', '&&', '||', '+=', '-='
])

export function tokenizeJs(source) {
  const tokens = []
  const len = source.length
  let i = 0
  let prevSig = null

  function canStartRegex() {
    if (!prevSig) return true
    if (prevSig.type === 'punct') return REGEX_PRECEDING_PUNCTS.has(prevSig.value)
    if (prevSig.type === 'ident') return REGEX_PRECEDING_KEYWORDS.has(prevSig.value)
    return false
  }

  while (i < len) {
    const ch = source[i]

    if (ch === ' ' || ch === '\t' || ch === '\r' || ch === '\n') {
      let j = i + 1
      while (j < len && (source[j] === ' ' || source[j] === '\t' || source[j] === '\r' || source[j] === '\n')) j++
      tokens.push({ type: 'ws', value: source.slice(i, j) })
      i = j
      continue
    }

    if (ch === '/' && source[i + 1] === '/') {
      let j = i + 2
      while (j < len && source[j] !== '\n') j++
      tokens.push({ type: 'comment', value: source.slice(i, j) })
      i = j
      continue
    }

    if (ch === '/' && source[i + 1] === '*') {
      let j = i + 2
      while (j < len && !(source[j] === '*' && source[j + 1] === '/')) j++
      j = Math.min(len, j + 2)
      tokens.push({ type: 'comment', value: source.slice(i, j) })
      i = j
      continue
    }

    if (ch === '\'' || ch === '"' || ch === '`') {
      const quote = ch
      let j = i + 1
      while (j < len) {
        if (source[j] === '\\') {
          j += 2
          continue
        }
        if (source[j] === quote) {
          j++
          break
        }
        j++
      }
      const tok = { type: 'string', value: source.slice(i, j) }
      tokens.push(tok)
      prevSig = tok
      i = j
      continue
    }

    if (ch === '/' && source[i + 1] !== '=' && canStartRegex()) {
      let j = i + 1
      let inClass = false
      while (j < len) {
        if (source[j] === '\\') {
          j += 2
          continue
        }
        if (source[j] === '[') inClass = true
        else if (source[j] === ']') inClass = false
        else if (source[j] === '/' && !inClass) {
          j++
          while (j < len && /[a-z]/i.test(source[j])) j++
          break
        }
        j++
      }
      const tok = { type: 'regex', value: source.slice(i, j) }
      tokens.push(tok)
      prevSig = tok
      i = j
      continue
    }

    if ((ch >= '0' && ch <= '9') || (ch === '.' && source[i + 1] >= '0' && source[i + 1] <= '9')) {
      let j = i + 1
      while (j < len && /[0-9a-fA-FxX._eE+-]/.test(source[j])) {
        if ((source[j] === '+' || source[j] === '-') && !/[eE]/.test(source[j - 1])) break
        j++
      }
      const tok = { type: 'number', value: source.slice(i, j) }
      tokens.push(tok)
      prevSig = tok
      i = j
      continue
    }

    if (/[A-Za-z_$]/.test(ch)) {
      let j = i + 1
      while (j < len && /[A-Za-z0-9_$]/.test(source[j])) j++
      const tok = { type: 'ident', value: source.slice(i, j) }
      tokens.push(tok)
      prevSig = tok
      i = j
      continue
    }

    const three = source.slice(i, i + 3)
    const two = source.slice(i, i + 2)
    let punct = ch
    if (three === '===' || three === '!==' || three === '...') {
      punct = three
    } else if (
      two === '==' || two === '!=' || two === '<=' || two === '>=' ||
      two === '&&' || two === '||' || two === '=>' || two === '+=' || two === '-='
    ) {
      punct = two
    }
    const tok = { type: 'punct', value: punct }
    tokens.push(tok)
    prevSig = tok
    i += punct.length
  }

  return tokens
}

function nextSigIndex(tokens, fromIdx) {
  let idx = fromIdx
  while (idx < tokens.length && (tokens[idx].type === 'ws' || tokens[idx].type === 'comment')) idx++
  return idx
}

function prevSigIndex(tokens, fromIdx) {
  let idx = fromIdx
  while (idx >= 0 && (tokens[idx].type === 'ws' || tokens[idx].type === 'comment')) idx--
  return idx
}

export function splitWearSessionCore(wscSource, gcSource) {
  const splitMarker = 'export function createWearGarageSession('
  const splitPos = wscSource.indexOf(splitMarker)
  if (splitPos <= 0) {
    throw new Error('Expected export function createWearGarageSession( in wear-session-core.mjs')
  }

  const rawHead = wscSource.slice(0, splitPos)
  const rawSession = wscSource.slice(splitPos)

  const helperNames = []
  for (const m of rawHead.matchAll(/^(?:export\s+)?(?:const|let|var|function)\s+([A-Za-z0-9_$]+)/gm)) {
    helperNames.push(m[1])
  }
  const helpersCode = rawHead.replace(/^\s*export\s+(?!default\b)/gm, '')
  const helperKeyOf = new Map(helperNames.map((name, idx) => [name, shortKey(idx)]))

  // Parse top-level statements inside `createWearGarageSession(options) { ... }`
  const toks = tokenizeJs(rawSession)
  let cursor = 0
  // Find parameter list `(options)` and opening `{` of createWearGarageSession
  while (cursor < toks.length && !(toks[cursor].type === 'punct' && toks[cursor].value === '(')) cursor++
  const paramNames = []
  cursor++
  while (cursor < toks.length && !(toks[cursor].type === 'punct' && toks[cursor].value === ')')) {
    if (toks[cursor].type === 'ident') paramNames.push(toks[cursor].value)
    cursor++
  }
  while (cursor < toks.length && !(toks[cursor].type === 'punct' && toks[cursor].value === '{')) cursor++
  const bodyStartIdx = cursor + 1

  // Find matching closing `}` of createWearGarageSession
  let braceDepth = 1
  let bodyEndIdx = bodyStartIdx
  while (bodyEndIdx < toks.length && braceDepth > 0) {
    const tk = toks[bodyEndIdx]
    if (tk.type === 'punct') {
      if (tk.value === '{') braceDepth++
      else if (tk.value === '}') {
        braceDepth--
        if (braceDepth === 0) break
      }
    }
    bodyEndIdx++
  }
  if (braceDepth !== 0) throw new Error('Unbalanced braces in createWearGarageSession')

  // Slice body tokens [bodyStartIdx, bodyEndIdx) into top-level statements at depth 0 (relative to body)
  const rawStmts = []
  let stmtStart = nextSigIndex(toks, bodyStartIdx)
  let dBrace = 0
  let dParen = 0
  let dBracket = 0

  for (let idx = stmtStart; idx < bodyEndIdx; idx++) {
    const tk = toks[idx]
    if (tk.type === 'ws' || tk.type === 'comment') continue
    const atTop = dBrace === 0 && dParen === 0 && dBracket === 0

    // Detect statement boundary on newline in semicolon-free ES2015 code
    if (atTop && idx > stmtStart) {
      let hasNewline = false
      for (let w = idx - 1; w >= stmtStart; w--) {
        if (toks[w].type === 'ws' || toks[w].type === 'comment') {
          if (toks[w].value.includes('\n')) hasNewline = true
        } else {
          break
        }
      }
      if (hasNewline) {
        const prev = toks[prevSigIndex(toks, idx - 1)]
        const startsNewStmt =
          (tk.type === 'ident' &&
            (tk.value === 'const' ||
              tk.value === 'let' ||
              tk.value === 'var' ||
              tk.value === 'function' ||
              tk.value === 'if' ||
              tk.value === 'for' ||
              tk.value === 'while' ||
              tk.value === 'return' ||
              tk.value === 'try')) &&
          prev &&
          !(prev.type === 'punct' && (prev.value === '=' || prev.value === ',' || prev.value === '?' || prev.value === ':' || prev.value === '&&' || prev.value === '||' || prev.value === '+')) &&
          !(prev.type === 'ident' && prev.value === 'else')
        if (startsNewStmt) {
          rawStmts.push(toks.slice(stmtStart, idx))
          stmtStart = idx
        }
      }
    }

    if (tk.type === 'punct') {
      if (tk.value === '{') dBrace++
      else if (tk.value === '}') dBrace--
      else if (tk.value === '(') dParen++
      else if (tk.value === ')') dParen--
      else if (tk.value === '[') dBracket++
      else if (tk.value === ']') dBracket--
      else if (tk.value === ';' && dBrace === 0 && dParen === 0 && dBracket === 0) {
        rawStmts.push(toks.slice(stmtStart, idx + 1))
        stmtStart = nextSigIndex(toks, idx + 1)
        idx = stmtStart - 1
      }
    }
  }
  if (stmtStart < bodyEndIdx) {
    const trailing = toks.slice(stmtStart, bodyEndIdx)
    if (trailing.some((t) => t.type !== 'ws' && t.type !== 'comment')) {
      rawStmts.push(trailing)
    }
  }

  // Filter `return { ... }` to only session methods referenced by garage-controller.mjs,
  // and drop dead gesture/picker top-level functions inside createWearGarageSession.
  const usedSessionMethods = new Set()
  for (const m of gcSource.matchAll(/\bsession\.([A-Za-z0-9_$]+)\b/g)) {
    usedSessionMethods.add(m[1])
  }
  const prunableFns = new Set([
    'stepPickerFocus',
    'openSettingsFromPicker',
    'isHomeGestureBlocked',
    'handleHomeLeftSwipe',
    'handleSinglePageVerticalSwipe',
    'onHomeTouchStart',
    'onHomeTouchEnd',
    'onHomeTouchCancel'
  ].filter((fn) => !usedSessionMethods.has(fn)))

  // Collect all top-level bindings inside createWearGarageSession
  const slotKeyOf = new Map()
  let nextSlot = 0
  for (const p of paramNames) {
    slotKeyOf.set(p, shortKey(nextSlot++))
  }

  const keptStmts = []
  for (const st of rawStmts) {
    const firstIdx = nextSigIndex(st, 0)
    const first = st[firstIdx]
    if (!first) continue
    if (first.type === 'ident' && first.value === 'function') {
      const nameIdx = nextSigIndex(st, firstIdx + 1)
      const fnName = st[nameIdx] && st[nameIdx].value
      if (prunableFns.has(fnName)) continue
      if (fnName && !slotKeyOf.has(fnName)) slotKeyOf.set(fnName, shortKey(nextSlot++))
      keptStmts.push({ kind: 'fn', fnName, nameIdx, tokens: st })
      continue
    }
    if (first.type === 'ident' && (first.value === 'const' || first.value === 'let' || first.value === 'var')) {
      const declNameIdx = nextSigIndex(st, firstIdx + 1)
      const varName = st[declNameIdx] && st[declNameIdx].value
      if (!varName) throw new Error('Expected variable identifier in createWearGarageSession')
      if (!slotKeyOf.has(varName)) slotKeyOf.set(varName, shortKey(nextSlot++))
      keptStmts.push({ kind: 'var', varName, firstIdx, declNameIdx, tokens: st })
      continue
    }
    if (first.type === 'ident' && first.value === 'return') {
      keptStmts.push({ kind: 'return', firstIdx, tokens: st })
      continue
    }
    keptStmts.push({ kind: 'other', tokens: st })
  }

  function rewriteExprTokens(exprTokens, initialLocalNames = new Set()) {
    // Track nested blocks & inner local declarations/params so shadowed identifiers are untouched
    const scopeStack = [new Set(initialLocalNames)]
    // Track whether each `{` is an object literal (`true`) or block (`false`)
    const braceIsObjectStack = []
    let pendingLocalDecl = false
    let pendingFnParams = false
    let inParamParens = false
    const out = []

    function isShadowed(name) {
      for (let s = scopeStack.length - 1; s >= 0; s--) {
        if (scopeStack[s].has(name)) return true
      }
      return false
    }

    for (let idx = 0; idx < exprTokens.length; idx++) {
      const tk = exprTokens[idx]
      if (tk.type === 'ws' || tk.type === 'comment') {
        out.push(tk.value)
        continue
      }

      const prevIdx = prevSigIndex(exprTokens, idx - 1)
      const prev = prevIdx >= 0 ? exprTokens[prevIdx] : null
      const nextIdx = nextSigIndex(exprTokens, idx + 1)
      const next = nextIdx < exprTokens.length ? exprTokens[nextIdx] : null

      if (tk.type === 'ident' && (tk.value === 'function' || tk.value === 'catch')) {
        pendingFnParams = true
        out.push(tk.value)
        continue
      }

      if (pendingFnParams && tk.type === 'ident') {
        // Named inner function declaration/expression
        scopeStack[scopeStack.length - 1].add(tk.value)
        out.push(tk.value)
        continue
      }

      if (pendingFnParams && tk.type === 'punct' && tk.value === '(') {
        pendingFnParams = false
        inParamParens = true
        scopeStack.push(new Set())
        out.push('(')
        continue
      }

      if (inParamParens) {
        if (tk.type === 'ident') {
          scopeStack[scopeStack.length - 1].add(tk.value)
        } else if (tk.type === 'punct' && tk.value === ')') {
          inParamParens = false
        }
        out.push(tk.value)
        continue
      }

      if (tk.type === 'punct' && tk.value === '{') {
        const isObj =
          !prev ||
          (prev.type === 'punct' &&
            (prev.value === '=' ||
              prev.value === '(' ||
              prev.value === ',' ||
              prev.value === ':' ||
              prev.value === '[' ||
              prev.value === '?' ||
              prev.value === '||' ||
              prev.value === '&&')) ||
          (prev.type === 'ident' && prev.value === 'return')
        braceIsObjectStack.push(isObj)
        if (!isObj) {
          scopeStack.push(new Set())
        }
        pendingLocalDecl = false
        out.push('{')
        continue
      }

      if (tk.type === 'punct' && tk.value === '}') {
        const wasObj = braceIsObjectStack.pop()
        if (!wasObj && scopeStack.length > 1) {
          scopeStack.pop()
        }
        pendingLocalDecl = false
        out.push('}')
        continue
      }

      if (tk.type === 'ident' && (tk.value === 'const' || tk.value === 'let' || tk.value === 'var')) {
        pendingLocalDecl = true
        out.push(tk.value)
        continue
      }

      if (pendingLocalDecl) {
        if (tk.type === 'ident' && (!prev || (prev.type === 'ident' && (prev.value === 'const' || prev.value === 'let' || prev.value === 'var')))) {
          scopeStack[scopeStack.length - 1].add(tk.value)
          pendingLocalDecl = false
          out.push(tk.value)
          continue
        }
      }

      if (tk.type === 'ident') {
        // Property access: `obj.prop`
        if (prev && prev.type === 'punct' && prev.value === '.') {
          out.push(tk.value)
          continue
        }
        // Object literal key: `{ key: value }`
        const inObjLiteral = braceIsObjectStack.length > 0 && braceIsObjectStack[braceIsObjectStack.length - 1]
        if (
          inObjLiteral &&
          next &&
          next.type === 'punct' &&
          next.value === ':' &&
          prev &&
          prev.type === 'punct' &&
          (prev.value === '{' || prev.value === ',')
        ) {
          out.push(tk.value)
          continue
        }
        if (!isShadowed(tk.value)) {
          if (slotKeyOf.has(tk.value)) {
            out.push('$s.' + slotKeyOf.get(tk.value))
            continue
          }
          if (helperKeyOf.has(tk.value)) {
            out.push('_h.' + helperKeyOf.get(tk.value))
            continue
          }
        }
      }

      out.push(tk.value)
    }

    return out.join('')
  }

  const rewrittenStmts = []
  let onPhoneMessageIdx = -1

  for (const item of keptStmts) {
    if (item.kind === 'var') {
      const slot = slotKeyOf.get(item.varName)
      const afterNameIdx = nextSigIndex(item.tokens, item.declNameIdx + 1)
      const afterTok = item.tokens[afterNameIdx]
      if (afterTok && afterTok.type === 'punct' && afterTok.value === '=') {
        const rhsTokens = item.tokens.slice(afterNameIdx + 1)
        const rhs = rewriteExprTokens(rhsTokens).trim().replace(/;\s*$/, '')
        rewrittenStmts.push(`$s.${slot} = ${rhs};`)
      } else {
        rewrittenStmts.push(`$s.${slot} = void 0;`)
      }
      continue
    }

    if (item.kind === 'fn') {
      if (item.fnName === 'onPhoneMessage') {
        onPhoneMessageIdx = rewrittenStmts.length
      }
      const slot = slotKeyOf.get(item.fnName)
      // Replace `function fnName(...)` with `function(...)`
      const fnRestTokens = [
        { type: 'ident', value: 'function' },
        ...item.tokens.slice(item.nameIdx + 1)
      ]
      const fnExpr = rewriteExprTokens(fnRestTokens).trim().replace(/;\s*$/, '')
      rewrittenStmts.push(`$s.${slot} = ${fnExpr};`)
      continue
    }

    if (item.kind === 'return') {
      const retSource = rewriteExprTokens(item.tokens)
      const retToks = tokenizeJs(retSource)
      let openBrace = -1
      let closeBrace = -1
      let depth = 0
      for (let ti = 0; ti < retToks.length; ti++) {
        const tk = retToks[ti]
        if (tk.type === 'punct' && tk.value === '{') {
          if (depth === 0) openBrace = ti
          depth++
        } else if (tk.type === 'punct' && tk.value === '}') {
          depth--
          if (depth === 0 && openBrace >= 0) {
            closeBrace = ti
            break
          }
        }
      }
      if (openBrace >= 0 && closeBrace > openBrace) {
        const props = []
        let propStart = nextSigIndex(retToks, openBrace + 1)
        let db = 0, dp = 0, dk = 0
        for (let ti = propStart; ti <= closeBrace; ti++) {
          const tk = retToks[ti]
          const isEnd = ti === closeBrace
          const isComma = !isEnd && db === 0 && dp === 0 && dk === 0 && tk.type === 'punct' && tk.value === ','
          if (isEnd || isComma) {
            const slice = retToks.slice(propStart, ti)
            const kIdx = nextSigIndex(slice, 0)
            const cIdx = kIdx < slice.length ? nextSigIndex(slice, kIdx + 1) : -1
            if (kIdx < slice.length) {
              const keyTok = slice[kIdx]
              const colonTok = cIdx >= 0 && cIdx < slice.length ? slice[cIdx] : null
              const propName = (keyTok.type === 'ident' && colonTok && colonTok.type === 'punct' && colonTok.value === ':')
                ? keyTok.value
                : null
              if (!propName || usedSessionMethods.has(propName)) {
                props.push(slice.map((t) => t.value).join('').trim())
              }
            }
            propStart = nextSigIndex(retToks, ti + 1)
            ti = propStart - 1
            continue
          }
          if (tk.type === 'punct') {
            if (tk.value === '{') db++
            else if (tk.value === '}') db--
            else if (tk.value === '(') dp++
            else if (tk.value === ')') dp--
            else if (tk.value === '[') dk++
            else if (tk.value === ']') dk--
          }
        }
        const prefix = retToks.slice(0, openBrace + 1).map((t) => t.value).join('')
        const suffix = retToks.slice(closeBrace).map((t) => t.value).join('').trim().replace(/;\s*$/, '')
        rewrittenStmts.push(`${prefix}\n  ${props.join(',\n  ')}\n${suffix};`)
      } else {
        rewrittenStmts.push(retSource.trim() + ';')
      }
      continue
    }

    rewrittenStmts.push(rewriteExprTokens(item.tokens).trim() + ';')
  }

  if (onPhoneMessageIdx <= 0) {
    throw new Error('Expected function onPhoneMessage split boundary in wear-session-core.mjs')
  }

  const part1Code = `function initSessionPart1($s, _h) {\n${rewrittenStmts.slice(0, onPhoneMessageIdx).join('\n')}\n}`
  const part2Code = `function initSessionPart2($s, _h) {\n${rewrittenStmts.slice(onPhoneMessageIdx).join('\n')}\n}`
  const optionsKey = slotKeyOf.get(paramNames[0] || 'options')
  const helpersMapExpr = `{ ${helperNames.map((n) => `${helperKeyOf.get(n)}: ${n}`).join(', ')} }`

  return {
    optionsKey,
    helperNames,
    helpersMapExpr,
    helpersCode,
    part1Code,
    part2Code
  }
}

function stripLocalImportsAndExports(source) {
  return source
    .replace(/^\s*import\s+[\s\S]*?from\s+['"]\.[^'"]+['"]\s*;?\s*$/gm, '')
    .replace(/^\s*export\s+(?!default\b)/gm, '')
}

function extractSystemImports(source) {
  const lines = []
  const body = source.replace(/^\s*import\s+[A-Za-z0-9_$]+\s+from\s+['"]@system\.[A-Za-z0-9_]+['"]\s*;?\s*$/gm, (m) => {
    lines.push(m.trim())
    return ''
  })
  return { systemImports: lines, body }
}

const BOOT_HML = '<div class="boot"></div>\n'
const BOOT_CSS = '.boot {\n  width: 454px;\n  height: 454px;\n  background-color: #091119;\n}\n'

const RUNTIME_BRIDGE = `import router from '@system.router'
var _NOOP_CTRL = {
  onShow: function () {},
  onHide: function () {},
  tapRefresh: function () {},
  tapEmptySetup: function () {},
  setWatchPage: function () {},
  cancelWaitingUnlock: function () {},
  tapSlot: function () {},
  holdStart: function () {},
  holdCancel: function () {},
  confirmExecute: function () {},
  dismissConfirm: function () {},
  selectVehicle: function () { return false },
  setLongPressEnabled: function () {},
  setTwoPageEnabled: function () {},
  setHapticsEnabled: function () {},
  selectThemeSource: function () {},
  setFingerprintMode: function () {},
  reconnectNow: function () {}
}
function _rt() {
  var inst = typeof getApp === 'function' ? getApp() : null
  var sh = inst && (inst.data || inst).shared
  return (sh && sh.runtime) || null
}
function getSharedWatchController() {
  var r = _rt()
  return (r && r.getSharedWatchController()) || _NOOP_CTRL
}
function subscribeWatchState(fn) {
  var r = _rt()
  return r ? r.subscribeWatchState(fn) : function () {}
}
function navigateToPage(uri) {
  var r = _rt()
  if (r) {
    r.navigateToPage(uri)
    return
  }
  var target = uri === 'pages/index/index' ? 'pages/home/home' : uri
  if (router && typeof router.replace === 'function') router.replace({ uri: target })
}`

export function stageHuaweiGtBundles(stageDir) {
  const manifest = path.join(stageDir, 'package.json')
  if (fs.existsSync(manifest)) {
    const pkg = JSON.parse(fs.readFileSync(manifest, 'utf8'))
    delete pkg.type
    fs.writeFileSync(manifest, JSON.stringify(pkg))
  }

  const configPath = path.join(stageDir, 'entry/src/main/config.json')
  const config = JSON.parse(fs.readFileSync(configPath, 'utf8'))
  config.module.js[0].pages = [
    'pages/index/index',
    'pages/session/session',
    'pages/loader/loader',
    'pages/home/home',
    'pages/settings/settings'
  ]
  fs.writeFileSync(configPath, JSON.stringify(config, null, 2) + '\n')

  const jsDir = path.join(stageDir, 'entry/src/main/js/MainAbility')
  const wscSrc = fs.readFileSync(path.join(jsDir, 'lib/wear-session-core.mjs'), 'utf8')
  const framesSrc = fs.readFileSync(path.join(jsDir, 'lib/frames.mjs'), 'utf8')
  const p2pSrc = fs.readFileSync(path.join(jsDir, 'lib/p2p-transport.mjs'), 'utf8')
  const wearengineRaw = fs.readFileSync(path.join(jsDir, 'lib/wearengine.js'), 'utf8')
  const appearanceSrc = fs.readFileSync(path.join(jsDir, 'lib/appearance.mjs'), 'utf8')
  const gcSrc = fs.readFileSync(path.join(jsDir, 'lib/garage-controller.mjs'), 'utf8')
  const runtimeRaw = fs.readFileSync(path.join(jsDir, 'lib/runtime.js'), 'utf8')

  const homeHml = fs.readFileSync(path.join(jsDir, 'pages/index/index.hml'), 'utf8')
  const homeCss = fs.readFileSync(path.join(jsDir, 'pages/index/index.css'), 'utf8')
  const homeJsRaw = fs.readFileSync(path.join(jsDir, 'pages/index/index.js'), 'utf8')
  const settingsJsRaw = fs.readFileSync(path.join(jsDir, 'pages/settings/settings.js'), 'utf8')

  const { optionsKey, helpersMapExpr, helpersCode, part1Code, part2Code } = splitWearSessionCore(wscSrc, gcSrc)
  const appearanceExports = [
    ...appearanceSrc.matchAll(/^export\s+(?:const|function)\s+([A-Za-z0-9_$]+)/gm)
  ].map((m) => m[1])

  // 1. app.js: WearEngine wrapper + 1 KB frame codec + P2P transport + session pure helpers
  const weParsed = extractSystemImports(wearengineRaw)
  const appSource = [
    ...weParsed.systemImports,
    stripLocalImportsAndExports(weParsed.body),
    stripLocalImportsAndExports(framesSrc),
    stripLocalImportsAndExports(p2pSrc),
    stripLocalImportsAndExports(helpersCode),
    `var shared = {
  PROTOCOL_VERSION: PROTOCOL_VERSION,
  helpers: ${helpersMapExpr},
  Builder: Builder,
  P2pClient: P2pClient,
  createTransport: createHuaweiP2pTransport,
  appearance: null,
  initSessionPart1: null,
  initSessionPart2: null,
  createWearGarageSession: function (options) {
    var $s = { ${optionsKey}: options }
    shared.initSessionPart1($s, shared.helpers)
    return shared.initSessionPart2($s, shared.helpers)
  },
  session: null,
  listeners: [],
  runtime: null
}
export default {
  data: { shared: shared },
  onCreate: function () {},
  onDestroy: function () {
    if (shared.session) shared.session.onDestroy()
    shared.session = null
    shared.runtime = null
    shared.listeners.length = 0
  }
}`
  ].join('\n\n') + '\n'
  fs.writeFileSync(path.join(jsDir, 'app.js'), appSource)

  // 2. pages/index/index.{hml,css,js}: Cold-start Bootstrap 1 (session state & slot builder)
  fs.writeFileSync(path.join(jsDir, 'pages/index/index.hml'), BOOT_HML)
  fs.writeFileSync(path.join(jsDir, 'pages/index/index.css'), BOOT_CSS)
  fs.writeFileSync(
    path.join(jsDir, 'pages/index/index.js'),
    `import router from '@system.router'
${part1Code}
export default {
  data: {},
  onInit: function () {
    var inst = typeof getApp === 'function' ? getApp() : null
    var sh = inst && (inst.data || inst).shared
    if (sh) sh.initSessionPart1 = initSessionPart1
  },
  onShow: function () {
    var inst = typeof getApp === 'function' ? getApp() : null
    var sh = inst && (inst.data || inst).shared
    var nextUri = (sh && sh.runtime) ? 'pages/home/home' : 'pages/session/session'
    if (router && typeof router.replace === 'function') router.replace({ uri: nextUri })
  }
}
`
  )

  // 3. pages/session/session.{hml,css,js}: Cold-start Bootstrap 2 (appearance + wire & interactive handlers)
  const sessionDir = path.join(jsDir, 'pages/session')
  fs.mkdirSync(sessionDir, { recursive: true })
  fs.writeFileSync(path.join(sessionDir, 'session.hml'), BOOT_HML)
  fs.writeFileSync(path.join(sessionDir, 'session.css'), BOOT_CSS)
  fs.writeFileSync(
    path.join(sessionDir, 'session.js'),
    `import router from '@system.router'
${stripLocalImportsAndExports(appearanceSrc)}
var _appearanceExports = { ${appearanceExports.map((n) => `${n}: ${n}`).join(', ')} }
${part2Code}
export default {
  data: {},
  onInit: function () {
    var inst = typeof getApp === 'function' ? getApp() : null
    var sh = inst && (inst.data || inst).shared
    if (sh) {
      sh.appearance = _appearanceExports
      sh.initSessionPart2 = initSessionPart2
    }
  },
  onShow: function () {
    var inst = typeof getApp === 'function' ? getApp() : null
    var sh = inst && (inst.data || inst).shared
    var nextUri = (sh && sh.runtime) ? 'pages/home/home' : 'pages/loader/loader'
    if (router && typeof router.replace === 'function') router.replace({ uri: nextUri })
  }
}
`
  )

  // 4. pages/loader/loader.{hml,css,js}: Cold-start Bootstrap 3 (garage-controller + native runtime bindings)
  const loaderDir = path.join(jsDir, 'pages/loader')
  fs.mkdirSync(loaderDir, { recursive: true })
  fs.writeFileSync(path.join(loaderDir, 'loader.hml'), BOOT_HML)
  fs.writeFileSync(path.join(loaderDir, 'loader.css'), BOOT_CSS)
  const rtParsed = extractSystemImports(runtimeRaw)
  const rtBody = stripLocalImportsAndExports(rtParsed.body)
    .replace(/new P2pClient\(\)/g, 'new (shared.P2pClient)()')
    .replace(/new Builder\(\)/g, 'new (shared.Builder)()')
    .replace('controller = createGarageController({', 'controller = _bindGarageController(shared.appearance)({')
    .replace(
      'router.replace({ uri: uri })',
      "router.replace({ uri: uri === 'pages/index/index' ? 'pages/home/home' : uri })"
    )
  const gcBody = [
    'function _bindGarageController(_a) {',
    `  var ${appearanceExports.map((n) => `${n} = _a.${n}`).join(', ')}`,
    stripLocalImportsAndExports(gcSrc),
    '  return createGarageController',
    '}'
  ].join('\n')
  fs.writeFileSync(
    path.join(loaderDir, 'loader.js'),
    [
      ...rtParsed.systemImports,
      gcBody,
      rtBody,
      `export default {
  data: {},
  onInit: function () {
    registerSharedRuntime()
  },
  onShow: function () {
    registerSharedRuntime()
    if (router && typeof router.replace === 'function') {
      router.replace({ uri: 'pages/home/home' })
    }
  }
}`
    ].join('\n\n') + '\n'
  )

  // 5. pages/home/home.{hml,css,js}: Main car-control cockpit UI
  const homeDir = path.join(jsDir, 'pages/home')
  fs.mkdirSync(homeDir, { recursive: true })
  fs.writeFileSync(path.join(homeDir, 'home.hml'), homeHml)
  fs.writeFileSync(path.join(homeDir, 'home.css'), homeCss)
  const homeJs = homeJsRaw.replace(
    /import\s*\{[\s\S]*?\}\s*from\s*['"]\.\.\/\.\.\/lib\/runtime\.js['"]/,
    RUNTIME_BRIDGE
  )
  if (!homeJs.includes('_NOOP_CTRL')) {
    throw new Error('Failed to inject runtime bridge into pages/home/home.js')
  }
  fs.writeFileSync(path.join(homeDir, 'home.js'), homeJs)

  // 6. pages/settings/settings.{hml,css,js}: Garage switcher & settings UI
  const settingsJs = settingsJsRaw.replace(
    /import\s*\{[\s\S]*?\}\s*from\s*['"]\.\.\/\.\.\/lib\/runtime\.js['"]/,
    RUNTIME_BRIDGE
  )
  if (!settingsJs.includes('_NOOP_CTRL')) {
    throw new Error('Failed to inject runtime bridge into pages/settings/settings.js')
  }
  fs.writeFileSync(path.join(jsDir, 'pages/settings/settings.js'), settingsJs)

  // Remove `lib/` completely from gt-stage so zero stray `.js` or `.mjs` files can ship
  // under `assets/js/MainAbility` (watch `walk_directory` compiles every `.js` file recursively).
  fs.rmSync(path.join(jsDir, 'lib'), { recursive: true, force: true })
}
