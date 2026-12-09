const PROTOCOL_VERSION = 1;
const PREVIEW_FEATURE = 'watch_status_preview';

function validNumber(value, max) {
    return typeof value === 'number' && isFinite(value) && value >= 0 && value <= max
        && Math.floor(value) === value ? value : null;
}

export function requestJson(id, type) {
    if (type !== 'hello' && type !== 'status' && type !== 'refresh') {
        throw new Error('Unsupported watch status request');
    }
    return JSON.stringify({ v: PROTOCOL_VERSION, id: id, type: type });
}

export function matchingReply(raw, pending) {
    if (typeof raw !== 'string' || raw.length > 1024) return null;
    try {
        const reply = JSON.parse(raw);
        if (!reply || reply.v !== PROTOCOL_VERSION || reply.id !== pending.id) return null;
        if (reply.type === 'reply' && reply.error) return reply;
        const expected = pending.type === 'hello' ? 'hello-reply' : 'reply';
        return reply.type === expected ? reply : null;
    } catch (error) {
        return null;
    }
}

export function supportsPreview(reply) {
    return reply.protocol === PROTOCOL_VERSION && Array.isArray(reply.features)
        && reply.features.indexOf(PREVIEW_FEATURE) !== -1;
}

export function compactSnapshot(vehicle) {
    if (!vehicle) return null;
    const total = validNumber(vehicle.totalKm, 99999);
    const electric = validNumber(vehicle.electricKm, 99999);
    const fuel = validNumber(vehicle.fuelKm, 99999);
    const battery = validNumber(vehicle.electricPercent, 100);
    const tank = validNumber(vehicle.fuelPercent, 100);
    const updated = validNumber(vehicle.updatedAt, 8640000000000000);
    if (!updated || (total === null && electric === null && fuel === null && battery === null && tank === null)) {
        return null;
    }
    return [total, electric, fuel, battery, tank, updated];
}

export function readCache(raw) {
    try {
        const values = JSON.parse(raw);
        if (!Array.isArray(values) || values.length !== 6) return null;
        return compactSnapshot({
            totalKm: values[0], electricKm: values[1], fuelKm: values[2],
            electricPercent: values[3], fuelPercent: values[4], updatedAt: values[5]
        });
    } catch (error) {
        return null;
    }
}

function pad(number) {
    return number < 10 ? '0' + number : '' + number;
}

function energyLine(label, mileage, percent) {
    if (mileage !== null) return label + ' ' + mileage + ' km';
    return percent === null ? '' : label + ' ' + percent + '%';
}

export function snapshotText(snapshot, cached) {
    const time = new Date(snapshot[5]);
    const dateText = pad(time.getMonth() + 1) + '-' + pad(time.getDate())
        + ' ' + pad(time.getHours()) + ':' + pad(time.getMinutes());
    const total = snapshot[0] !== null ? snapshot[0]
        : (snapshot[2] === null ? snapshot[1] : (snapshot[1] === null ? snapshot[2] : null));
    return {
        range: total === null ? (snapshot[3] === null ? '— km' : snapshot[3] + '%') : total + ' km',
        energy: [energyLine('电', snapshot[1], snapshot[3]), energyLine('油', snapshot[2], snapshot[4])]
            .filter(Boolean).join(' · '),
        updated: (cached ? '上次 ' : '更新 ') + dateText
    };
}
