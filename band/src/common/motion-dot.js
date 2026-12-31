const CHARGING_INACTIVE_MOTION_RE = /未充电|未插枪|已充满|充电完成|充电结束|补能完成/g
const CHARGING_FORCE_ACTIVE_MOTION_RE = /正在充电|充电中|快充中|慢充中|超充中|充电剩余/
const CHARGING_ACTIVE_MOTION_RE = /正在充电|充电中|^充电$|充电\s*·|充电剩余|(?:预计|剩余|还需|约|\d).*充满|快充|慢充|超充|超级充电|补能中|正在补能|已插枪/
const WARNING_SEGMENT_MOTION_RE = /未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/
const BENIGN_CHARGING_SEGMENT_RE = /^(?:已驻车|驻车|已停车|停车|停止行驶|停驶|已锁车|已上锁|已闭锁|已锁|车门已锁|车门已关闭|车窗已关|站岗中|守卫模式|哨兵模式|车辆守卫|已设防|正在充电|充电中|充电|正在补能|补能中|已插枪|快充中|快充|慢充中|慢充|超充中|超充|超级充电|CLTC|WLTC|NEDC)$/i

function wearMotionCharCount(value) {
  return typeof value === 'string' ? Array.from(value).length : 0
}

function extractCompactChargingEta(text) {
  if (!text) return ''
  const dayClock = /(?:预计)?\s*((?:明日|明天|次日|今晚|今日)\s*\d{1,2}(?::\d{2}|点|时)?)\s*充满/.exec(text)
  if (dayClock) {
    return dayClock[1].replace(/\s+/g, '') + '充满'
  }
  const clock = /(?:预计)?\s*(\d{1,2}:\d{2})\s*充满/.exec(text)
  if (clock) {
    return clock[1] + '充满'
  }
  const decH = /(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)\s*(\d+\.\d+)\s*(?:小时|时)(?:后)?(?:充满|完成|结束)?/.exec(text)
  if (decH) {
    return '剩' + decH[1] + '小时'
  }
  const hm = /(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)?\s*0*(\d+)\s*(?:小时|时|h|H)\s*(?:0*(\d+)\s*(?:分钟|分|min|m|M)?)?(?:后)?(?:充满|完成|结束)?/.exec(text)
  if (hm) {
    const h = Number(hm[1])
    const hasMin = hm[2] !== undefined && hm[2] !== ''
    const m = hasMin ? Number(hm[2]) : 0
    if (h > 0 && m > 0) return '剩' + h + '小时' + m + '分'
    if (h > 0) return '剩' + h + '小时'
    if (hasMin && m > 0) return '剩' + m + '分'
    return '即将充满'
  }
  const mOnly = /(?:(?:预计剩余|充电剩余|剩余时间|预计还需|还需|预计|剩余|约|需)\s*0*(\d+)\s*(?:分钟|分|min)(?:后)?(?:充满|完成|结束)?|0*(\d+)\s*(?:分钟|分|min)(?:后)?(?:充满|完成))/.exec(text)
  if (mOnly) {
    const mins = Number(mOnly[1] !== undefined ? mOnly[1] : mOnly[2])
    return mins > 0 ? ('剩' + mins + '分') : '即将充满'
  }
  return ''
}

export function compactWearChargingMotion(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (!value || wearMotionCharCount(value) <= 8) return value
  const activeCheck = CHARGING_FORCE_ACTIVE_MOTION_RE.test(value)
    ? value
    : value.replace(CHARGING_INACTIVE_MOTION_RE, '')
  if (!CHARGING_ACTIVE_MOTION_RE.test(activeCheck)) return value

  const rawParts = value.split(/\s*(?:[·|｜/]|，|,)\s*/)
  const warnings = []
  let speedTag = ''
  let eta = ''
  const extras = []

  for (let i = 0; i < rawParts.length; i++) {
    const part = rawParts[i] ? rawParts[i].trim() : ''
    if (!part) continue
    if (/超充|超级充电/.test(part)) speedTag = '超充'
    else if (!speedTag && /快充/.test(part)) speedTag = '快充'
    else if (!speedTag && /慢充/.test(part)) speedTag = '慢充'

    if (WARNING_SEGMENT_MOTION_RE.test(part)) {
      if (warnings.indexOf(part) === -1) warnings.push(part)
      continue
    }
    const parsedEta = extractCompactChargingEta(part)
    if (parsedEta) {
      if (!eta) eta = parsedEta
      continue
    }
    if (BENIGN_CHARGING_SEGMENT_RE.test(part)) continue
    const kwMatch = /^(\d+(?:\.\d+)?\s*kW)$/i.exec(part)
    if (kwMatch) {
      extras.push(kwMatch[1].replace(/\s+/g, ''))
      continue
    }
    const cleanedPart = part
      .replace(/正在充电|充电中/g, '充电')
      .replace(/预计剩余|充电剩余|剩余时间/g, '剩')
      .replace(/分钟/g, '分')
      .replace(/后充满/g, '充满')
      .trim()
    if (cleanedPart && cleanedPart !== '充电') extras.push(cleanedPart)
  }

  if (!eta) eta = extractCompactChargingEta(value)

  if (eta) {
    if (warnings.length > 0) {
      const chargeTail = eta === '即将充满'
        ? eta
        : ((speedTag || '充') + eta.replace(/^剩/, ''))
      return warnings[0] + ' · ' + chargeTail
    }
    const head = speedTag || (extras.length > 0 && /^\d+(?:\.\d+)?kW$/i.test(extras[0]) ? ('充' + extras[0]) : '充电')
    return head + ' · ' + eta
  }

  const out = []
  if (warnings.length > 0) out.push(warnings[0])
  out.push(speedTag || '充电中')
  for (let j = 0; j < extras.length && out.length < 3; j++) {
    if (out.indexOf(extras[j]) === -1) out.push(extras[j])
  }
  const joined = out.join(' · ')
  return wearMotionCharCount(joined) < wearMotionCharCount(value) ? joined : value
}

export function vehicleMotionTone(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (WARNING_SEGMENT_MOTION_RE.test(value)) return 'warning'
  if ((!/未充电|未插枪|已充满|充电完成|充电结束|补能完成/.test(value) || CHARGING_FORCE_ACTIVE_MOTION_RE.test(value)) && CHARGING_ACTIVE_MOTION_RE.test(value)) return 'charging'
  if (/已驻车|^驻车$|已停车|^停车$|停止行驶|停驶/.test(value)) return 'parked'
  if (/行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$/.test(value)) return 'driving'
  return 'unknown'
}

export function vehicleMotionDot(motion, day) {
  const tone = vehicleMotionTone(motion)
  if (tone === 'warning') return day ? '#9f4a13' : '#ffb16a'
  if (tone === 'charging') return day ? '#683bbc' : '#c7a7ff'
  if (tone === 'parked') return day ? '#17648f' : '#53b9f5'
  if (tone === 'driving') return day ? '#176e63' : '#55d8c8'
  return day ? '#667787' : '#8999a6'
}
