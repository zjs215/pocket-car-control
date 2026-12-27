const CACHE_KEY = 'vehicle-snapshot'

export function rangeText(value) {
  return typeof value === 'number' && value >= 0 ? String(value) : '—'
}

export function readSnapshot(onRead, onDone) {
  let finished = false
  const finish = () => {
    if (finished) return
    finished = true
    if (typeof onDone === 'function') onDone()
  }
  try {
    const storage = require('@system.storage')
    storage.get({
      key: CACHE_KEY,
      success: value => {
        if (value) {
          let snapshot
          try {
            snapshot = JSON.parse(value)
          } catch (_) {
            snapshot = null
          }
          if (snapshot && (snapshot.updatedAt > 0 || parkingFor(snapshot, snapshot.vehicleId))) onRead(snapshot, value)
        }
        finish()
      },
      fail: finish
    })
  } catch (_) {
    // Render the first screen even when storage is unavailable.
    finish()
  }
}

export function parkingFor(vehicle, owner) {
  const card = vehicle && vehicle.parking
  if (typeof owner !== 'string' || !owner.trim() || !card || typeof card.spot !== 'string'
    || !card.spot.trim() || card.spot.length > 20 || typeof card.at !== 'number'
    || !(card.at > 0 && card.at < 10000000000000)) return null
  const when = new Date(card.at)
  const pad = n => (n < 10 ? '0' : '') + n
  const time = pad(when.getMonth() + 1) + '-' + pad(when.getDate()) + ' ' + pad(when.getHours()) + ':' + pad(when.getMinutes())
  const remindAt = typeof card.remindAt === 'number' && card.remindAt > card.at
    && card.remindAt < 10000000000000 && Math.floor(card.remindAt) === card.remindAt ? card.remindAt : 0
  return { spot: card.spot.trim(), note: typeof card.note === 'string' ? card.note.slice(0, 18) : '', time, remindAt }
}

export function writeSnapshot(value, onFailure) {
  try {
    const storage = require('@system.storage')
    storage.set({ key: CACHE_KEY, value, fail: onFailure })
  } catch (_) {
    onFailure()
  }
}
