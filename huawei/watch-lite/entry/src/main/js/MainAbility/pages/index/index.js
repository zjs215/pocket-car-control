import storage from '@system.storage';
import { P2pClient, Message, Builder } from '../wearengine.js';
import { PHONE_PACKAGE, PHONE_CERT_SHA256 } from '../phone-identity.js';
import { compactSnapshot, matchingReply, readCache, requestJson, snapshotText, supportsPreview } from './status.js';

const CACHE_KEY = 'watch-car-status-v1';
const POLL_MS = 12000;
const RETRY_MS = 5000;
const MAX_RETRY_MS = 30000;
const START_TIMEOUT_MS = 8000;
const MIN_SDK_WITH_FINGERPRINT = 302;

export default {
    data: {
        connection: '未连接',
        range: '— km',
        energy: '',
        lock: '',
        updated: '等待车况',
        refreshText: '刷新',
        notice: ''
    },

    onInit() {
        this.sequence = 0;
        storage.get({
            key: CACHE_KEY,
            default: '',
            success: raw => {
                if (this.snapshot || this.destroyed) return;
                const snapshot = readCache(raw);
                if (snapshot) {
                    this.savedSnapshot = raw;
                    this.showSnapshot(snapshot, true);
                }
            }
        });
    },

    onShow() {
        if (this.visible) return;
        this.visible = true;
        this.retryMs = RETRY_MS;
        this.connect();
    },

    onHide() {
        this.visible = false;
        this.closeConnection();
        this.setOffline('');
    },

    onDestroy() {
        this.destroyed = true;
        this.onHide();
    },

    connect() {
        this.closeConnection();
        if (!/^[A-F0-9]{64}$/.test(PHONE_CERT_SHA256)) {
            this.setOffline('请核对配套手机包签名');
            return;
        }
        this.connection = '连接中';
        this.refreshText = '连接中';
        this.notice = '';
        try {
            const client = new P2pClient();
            this.client = client;
            this.registerWhenReady(client, Date.now() + START_TIMEOUT_MS);
        } catch (error) {
            this.retry('手表通信暂不可用');
        }
    },

    registerWhenReady(client, deadline) {
        if (!this.visible || this.client !== client) return;
        if (typeof client.version === 'undefined' && Date.now() < deadline) {
            // The pinned Wear Engine JS SDK sets version after its native callback.
            this.next = setTimeout(() => this.registerWhenReady(client, deadline), 100);
            return;
        }
        if (!(Number(client.version) >= MIN_SDK_WITH_FINGERPRINT)) {
            this.retry('手表通信暂不可用');
            return;
        }
        try {
            client.setPeerPkgName(PHONE_PACKAGE);
            client.setPeerFingerPrint(PHONE_CERT_SHA256);
            this.registered = true;
            this.deadline = setTimeout(() => this.retry('等待通信超时'), START_TIMEOUT_MS);
            client.registerReceiver({
                onSuccess: () => {
                    if (!this.visible || this.client !== client || this.pending || this.ready) return;
                    clearTimeout(this.deadline);
                    this.send('hello');
                },
                onFailure: () => {
                    if (this.client === client) this.retry('手表通信暂不可用');
                },
                onReceiveMessage: raw => {
                    if (this.client === client && this.visible) this.receive(raw);
                }
            });
        } catch (error) {
            this.retry('手表通信暂不可用');
        }
    },

    closeConnection() {
        clearTimeout(this.deadline);
        clearTimeout(this.next);
        const client = this.client;
        const registered = this.registered;
        this.client = null;
        this.registered = false;
        this.ready = false;
        this.pending = null;
        if (client && registered) {
            try {
                client.unregisterReceiver({ onSuccess() {} });
            } catch (error) {
                console.info('Wear Engine receiver could not be released');
            }
        }
    },

    setOffline(message) {
        this.connection = '未连接';
        this.refreshText = '连接';
        this.notice = message;
        this.lock = '';
        if (this.snapshot) this.showSnapshot(this.snapshot, true);
    },

    retry(message) {
        this.closeConnection();
        this.setOffline(message);
        if (this.visible) {
            this.next = setTimeout(() => this.connect(), this.retryMs);
            this.retryMs = Math.min(this.retryMs * 2, MAX_RETRY_MS);
        }
    },

    refresh() {
        if (!this.visible || this.pending || this.connection === '连接中') return;
        if (this.ready) this.send('refresh');
        else this.connect();
    },

    send(type) {
        if (!this.client || this.pending) return;
        clearTimeout(this.next);
        const id = Date.now().toString(36) + '_' + (++this.sequence).toString(36);
        const pending = { id: id, type: type };
        this.pending = pending;
        const wait = type === 'refresh' ? 16000 : START_TIMEOUT_MS;
        if (type === 'refresh') {
            this.notice = '';
            this.refreshText = '刷新中';
        }
        this.deadline = setTimeout(() => this.retry('请检查手机端通信'), wait);
        const fail = () => {
            if (this.pending === pending) this.retry('请检查手机端通信');
        };
        try {
            const builder = new Builder();
            builder.setDescription(requestJson(id, type));
            const request = new Message();
            request.builder = builder;
            this.client.send(request, {
                onSuccess() {},
                onFailure: fail,
                onSendResult(result) {
                    if (result && result.code !== 207) fail();
                },
                onSendProgress() {}
            });
        } catch (error) {
            fail();
        }
    },

    receive(raw) {
        const pending = this.pending;
        if (!pending) return;
        const reply = matchingReply(raw, pending);
        if (!reply) return;
        clearTimeout(this.deadline);
        this.pending = null;
        if (reply.error) {
            this.retry(reply.error === 'too_large' ? '手机回包超限' : '手机暂无法读取车况');
            return;
        }
        if (pending.type === 'hello') {
            if (supportsPreview(reply)) {
                this.ready = true;
                this.send('status');
            } else {
                this.retry('请更新配套手机端');
            }
            return;
        }
        if (reply.mode !== 'live') {
            this.retry('手机暂无法读取车况');
            return;
        }
        this.connection = '已连接';
        this.refreshText = '刷新';
        this.retryMs = RETRY_MS;
        const snapshot = compactSnapshot(reply.vehicle);
        if (snapshot) {
            this.showSnapshot(snapshot, Boolean(reply.vehicleCached));
            this.saveSnapshot(snapshot);
        } else if (this.snapshot) {
            this.showSnapshot(this.snapshot, true);
        }
        this.lock = '';
        if (snapshot && !reply.vehicleCached) {
            if (reply.lockState === 'locked') this.lock = '已上锁';
            if (reply.lockState === 'unlocked') this.lock = '未上锁';
        }
        this.notice = pending.type === 'refresh' ? (reply.status === 'refreshed' ? '车况已更新' : '暂未收到新车况')
            : (snapshot ? '' : '请在手机确认车况卡片');
        this.next = setTimeout(() => this.send('status'), POLL_MS);
    },

    showSnapshot(snapshot, cached) {
        this.snapshot = snapshot;
        const labels = snapshotText(snapshot, cached);
        this.range = labels.range;
        this.energy = labels.energy;
        this.updated = labels.updated;
    },

    saveSnapshot(snapshot) {
        const encoded = JSON.stringify(snapshot);
        if (encoded === this.savedSnapshot) return;
        storage.set({
            key: CACHE_KEY,
            value: encoded,
            success: () => {
                this.savedSnapshot = encoded;
            }
        });
    }
};
