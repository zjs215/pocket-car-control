const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const pagePath = path.resolve(__dirname, '../entry/src/main/js/MainAbility/pages/index/index.js');

function fakeClock() {
    let time = 0;
    let sequence = 0;
    const timers = new Map();
    return {
        setTimeout(fn, delay) {
            timers.set(++sequence, { fn, at: time + delay });
            return sequence;
        },
        clearTimeout(id) {
            timers.delete(id);
        },
        advance(ms) {
            const end = time + ms;
            while (true) {
                const first = [...timers].sort((left, right) => left[1].at - right[1].at)[0];
                if (!first || first[1].at > end) break;
                const [id, next] = first;
                time = next.at;
                timers.delete(id);
                next.fn();
            }
            time = end;
        }
    };
}

async function loadWatch(cached = '') {
    let receiver;
    let certificate;
    let saved = cached;
    const requests = [];
    const clock = fakeClock();
    const wearEngine = {
        getWearEngineVersion({ complete }) {
            clock.setTimeout(() => complete('5.0.0.401'), 30);
        },
        setPackageName({ appName, complete }) {
            assert.equal(appName, 'com.otrong.carcontrol.phone');
            complete();
        },
        setFingerprint({ appCert, complete }) {
            assert.match(appCert, /^[0-9A-F]{64}$/);
            certificate = appCert;
            complete();
        },
        subscribeMsg({ success }) {
            assert.ok(certificate, 'The phone fingerprint must be set before subscribing');
            receiver = success;
            success({ isRegister: true });
        },
        unsubscribeMsg() {
            receiver = undefined;
        },
        sendMsg({ bundleName, message, success }) {
            assert.equal(bundleName, 'com.otrong.carcontrol.phone');
            requests.push(JSON.parse(message));
            success();
        }
    };
    const storage = {
        get({ success }) {
            success(saved);
        },
        set({ value, success }) {
            assert.ok(Buffer.byteLength(value, 'utf8') < 128);
            saved = value;
            success();
        }
    };
    const context = vm.createContext({
        console: { info() {}, error() {} },
        setTimeout: clock.setTimeout,
        clearTimeout: clock.clearTimeout
    });
    const modules = new Map();
    function nativeModule(name, value) {
        modules.set(name, new vm.SyntheticModule(['default'], function () {
            this.setExport('default', value);
        }, { context, identifier: name }));
    }
    nativeModule('@system.wearengine', wearEngine);
    nativeModule('@system.storage', storage);
    async function moduleFor(filename) {
        if (!modules.has(filename)) {
            const code = await fs.readFile(filename, 'utf8');
            modules.set(filename, new vm.SourceTextModule(code, { context, identifier: filename }));
        }
        return modules.get(filename);
    }
    const pageModule = await moduleFor(pagePath);
    await pageModule.link((specifier, parent) => moduleFor(specifier.startsWith('@')
        ? specifier
        : path.resolve(path.dirname(parent.identifier), specifier)));
    await pageModule.evaluate();
    const definition = pageModule.namespace.default;
    const page = { ...definition, ...definition.data };
    page.onInit();
    return {
        page,
        requests,
        clock,
        get saved() { return saved; },
        get receiver() { return receiver; },
        deliver(fields) {
            const message = JSON.stringify({ v: 1, id: requests.at(-1).id, ...fields });
            receiver({ message });
        }
    };
}

test('the official Lite SDK handshake, status and refresh update the read-only page', async () => {
    const watch = await loadWatch();
    watch.page.onShow();
    assert.equal(watch.requests.length, 0);
    watch.clock.advance(100);
    assert.equal(watch.requests.at(-1).type, 'hello');
    watch.deliver({
        type: 'hello-reply', protocol: 1, phoneApp: '0.5.65-huawei-preview',
        features: ['refresh', 'watch_status_preview']
    });
    assert.equal(watch.requests.at(-1).type, 'status');
    watch.deliver({ id: 'old-request', type: 'reply', mode: 'live' });
    assert.equal(watch.page.connection, '连接中');
    watch.deliver({
        type: 'reply', mode: 'live', status: 'ready', lockState: 'locked',
        vehicle: { totalKm: 734, electricKm: 0, fuelKm: 734, updatedAt: 1795844220000 }
    });
    assert.equal(watch.page.connection, '已连接');
    assert.equal(watch.page.range, '734 km');
    assert.equal(watch.page.lock, '已上锁');
    assert.match(watch.page.energy, /电 0 km/);
    watch.page.refresh();
    assert.equal(watch.requests.at(-1).type, 'refresh');
    watch.deliver({
        type: 'reply', mode: 'live', status: 'refreshed', lockState: 'unlocked',
        vehicle: { totalKm: 658, electricPercent: 81, updatedAt: 1795844280000 }
    });
    assert.equal(watch.page.range, '658 km');
    assert.equal(watch.page.lock, '未上锁');
    assert.equal(watch.page.notice, '车况已更新');
    assert.equal(JSON.parse(watch.saved)[0], 658);
    assert.deepEqual(watch.requests.map(request => request.type), ['hello', 'status', 'refresh']);
});

test('cached data is old, and a hidden page drops callbacks and stops polling', async () => {
    const watch = await loadWatch('[734,0,734,0,46,1795844220000]');
    assert.match(watch.page.updated, /^上次 /);
    assert.equal(watch.page.lock, '');
    watch.page.onShow();
    watch.clock.advance(100);
    const staleReceiver = watch.receiver;
    const oldId = watch.requests.at(-1).id;
    watch.page.onHide();
    staleReceiver({ message: JSON.stringify({ v: 1, id: oldId, type: 'hello-reply', protocol: 1,
        features: ['watch_status_preview'] }) });
    watch.clock.advance(30000);
    assert.equal(watch.requests.length, 1);
    assert.equal(watch.page.connection, '未连接');
    assert.equal(watch.page.range, '734 km');
    assert.equal(watch.receiver, undefined);
});

test('a timed-out refresh preserves old data and reconnects for the next snapshot', async () => {
    const watch = await loadWatch('[734,0,734,0,46,1795844220000]');
    watch.page.onShow();
    watch.clock.advance(100);
    const hello = { type: 'hello-reply', protocol: 1, features: ['watch_status_preview'] };
    watch.deliver(hello);
    watch.deliver({
        type: 'reply', mode: 'live', status: 'ready', lockState: 'locked',
        vehicle: { totalKm: 734, updatedAt: 1795844220000 }
    });
    watch.page.refresh();
    assert.equal(watch.requests.at(-1).type, 'refresh');
    watch.clock.advance(16000);
    assert.equal(watch.page.connection, '未连接');
    assert.equal(watch.page.notice, '请检查手机端通信');
    assert.match(watch.page.updated, /^上次 /);
    assert.equal(watch.page.lock, '');
    assert.equal(watch.page.range, '734 km');

    watch.page.refresh();
    watch.clock.advance(100);
    assert.equal(watch.requests.at(-1).type, 'hello');
    watch.deliver(hello);
    watch.deliver({
        type: 'reply', mode: 'live', status: 'ready',
        vehicle: { totalKm: 690, updatedAt: 1795844280000 }
    });
    assert.equal(watch.page.connection, '已连接');
    assert.equal(watch.page.range, '690 km');
    assert.match(watch.page.updated, /^更新 /);
});
