import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { display, window } from '@kit.ArkUI';
import { BusinessError } from '@kit.BasicServicesKit';
import { fileIo as fs } from '@kit.CoreFileKit';
import { formBindingData, formProvider } from '@kit.FormKit';
import { vibrator } from '@kit.SensorServiceKit';
import { wearEngine } from '@kit.WearEngine';

import {
  BrightnessAdapter,
  FileStoreAdapter,
  FormCardSinkAdapter,
  FormCardSummary,
  GarageController,
  GarageViewState,
  HapticsAdapter,
  KeyValueStorageAdapter,
  FORM_CARD_STORAGE_KEY,
  createGarageController
} from './garage-controller';
import {
  ConnectedPeerDevice,
  StageP2pTransport,
  StageTransportHooks,
  StageWearEngineBridge,
  createHuaweiStageP2pTransport
} from './stage-p2p-transport';

export const PREFS_FILE_NAME: string = 'pocket_car_stage_prefs';
export const FORM_IDS_KEY: string = 'pcc.hw.stage.formIds.v1';
const ASSET_SUBDIR: string = 'pcc_assets';

class StageBridgeImpl implements StageWearEngineBridge {
  private context: common.UIAbilityContext;
  private msgCallbacks: Map<string, Callback<wearEngine.P2pMessage>> = new Map();
  private fileCallbacks: Map<string, Callback<wearEngine.P2pFile>> = new Map();

  constructor(context: common.UIAbilityContext) {
    this.context = context;
  }

  async getConnectedDevices(): Promise<ConnectedPeerDevice[]> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return [];
    }
    const deviceClient: wearEngine.DeviceClient = wearEngine.getDeviceClient(this.context);
    const devices: wearEngine.Device[] = await deviceClient.getConnectedDevices();
    const out: ConnectedPeerDevice[] = [];
    for (let i = 0; i < devices.length; i++) {
      const d = devices[i];
      if (d && d.randomId) {
        const item: ConnectedPeerDevice = {
          randomId: d.randomId,
          name: d.name ? d.name : ''
        };
        out.push(item);
      }
    }
    return out;
  }

  async isRemoteAppInstalled(randomId: string, bundleName: string): Promise<boolean> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return false;
    }
    const p2pClient: wearEngine.P2pClient = wearEngine.getP2pClient(this.context);
    return await p2pClient.isRemoteAppInstalled(randomId, bundleName);
  }

  private buildAppParam(bundleName: string, fingerprint: string): wearEngine.P2pAppParam {
    const remoteApp: wearEngine.AppInfo = {
      bundleName: bundleName,
      fingerprint: fingerprint
    };
    const param: wearEngine.P2pAppParam = {
      remoteApp: remoteApp
    };
    return param;
  }

  private receiverKey(randomId: string, bundleName: string, fingerprint: string): string {
    return randomId + '|' + bundleName + '|' + fingerprint;
  }

  async registerMessageReceiver(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    callback: (content: Uint8Array) => void
  ): Promise<void> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return;
    }
    const p2pClient: wearEngine.P2pClient = wearEngine.getP2pClient(this.context);
    const key: string = this.receiverKey(randomId, bundleName, fingerprint);
    const nativeCb: Callback<wearEngine.P2pMessage> = (msg: wearEngine.P2pMessage): void => {
      if (msg && msg.content) {
        callback(msg.content);
      }
    };
    this.msgCallbacks.set(key, nativeCb);
    await p2pClient.registerMessageReceiver(randomId, this.buildAppParam(bundleName, fingerprint), nativeCb);
  }

  async unregisterMessageReceiver(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    _callback: (content: Uint8Array) => void
  ): Promise<void> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return;
    }
    const key: string = this.receiverKey(randomId, bundleName, fingerprint);
    const nativeCb = this.msgCallbacks.get(key);
    if (!nativeCb) {
      return;
    }
    this.msgCallbacks.delete(key);
    const p2pClient: wearEngine.P2pClient = wearEngine.getP2pClient(this.context);
    await p2pClient.unregisterMessageReceiver(randomId, this.buildAppParam(bundleName, fingerprint), nativeCb);
  }

  async registerFileReceiver(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    callback: (received: object) => void
  ): Promise<void> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return;
    }
    const p2pClient: wearEngine.P2pClient = wearEngine.getP2pClient(this.context);
    const key: string = this.receiverKey(randomId, bundleName, fingerprint);
    const nativeCb: Callback<wearEngine.P2pFile> = (p2pFile: wearEngine.P2pFile): void => {
      if (p2pFile && p2pFile.file) {
        callback(p2pFile as object);
      }
    };
    this.fileCallbacks.set(key, nativeCb);
    await p2pClient.registerFileReceiver(randomId, this.buildAppParam(bundleName, fingerprint), nativeCb);
  }

  async unregisterFileReceiver(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    _callback: (received: object) => void
  ): Promise<void> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return;
    }
    const key: string = this.receiverKey(randomId, bundleName, fingerprint);
    const nativeCb = this.fileCallbacks.get(key);
    if (!nativeCb) {
      return;
    }
    this.fileCallbacks.delete(key);
    const p2pClient: wearEngine.P2pClient = wearEngine.getP2pClient(this.context);
    await p2pClient.unregisterFileReceiver(randomId, this.buildAppParam(bundleName, fingerprint), nativeCb);
  }

  async sendMessage(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    content: Uint8Array
  ): Promise<number> {
    if (!canIUse('SystemCapability.Health.WearEngine')) {
      return 206;
    }
    const p2pClient: wearEngine.P2pClient = wearEngine.getP2pClient(this.context);
    const msg: wearEngine.P2pMessage = { content: content };
    const res: wearEngine.P2pResult = await p2pClient.sendMessage(
      randomId,
      this.buildAppParam(bundleName, fingerprint),
      msg
    );
    return res.code;
  }

  persistReceivedFile(received: object, safeFileName: string): string {
    const p2pFile = received as wearEngine.P2pFile;
    if (!p2pFile || !p2pFile.file) {
      return '';
    }
    const dirPath: string = this.context.filesDir + '/' + ASSET_SUBDIR;
    try {
      if (!fs.accessSync(dirPath)) {
        fs.mkdirSync(dirPath, true);
      }
      const targetPath: string = dirPath + '/' + safeFileName;
      fs.copyFileSync(p2pFile.file.fd, targetPath);
      return 'file://' + targetPath;
    } catch (_err) {
      return '';
    } finally {
      try {
        fs.closeSync(p2pFile.file);
      } catch (_closeErr) {
      }
    }
  }

  closeRawReceivedFile(received: object): void {
    const p2pFile = received as wearEngine.P2pFile;
    if (p2pFile && p2pFile.file) {
      try {
        fs.closeSync(p2pFile.file);
      } catch (_err) {
      }
    }
  }

  onServiceDie(callback: () => void): void {
    if (canIUse('SystemCapability.Health.WearEngine')) {
      try {
        wearEngine.on('serviceDie', callback);
      } catch (_err) {
      }
    }
  }

  offServiceDie(callback: () => void): void {
    if (canIUse('SystemCapability.Health.WearEngine')) {
      try {
        wearEngine.off('serviceDie', callback);
      } catch (_err) {
      }
    }
  }
}

class StageStorageAdapter implements KeyValueStorageAdapter {
  private pref: preferences.Preferences | null = null;
  private context: common.Context;

  constructor(context: common.Context) {
    this.context = context;
  }

  private ensurePrefs(): preferences.Preferences | null {
    if (this.pref) {
      return this.pref;
    }
    try {
      this.pref = preferences.getPreferencesSync(this.context, { name: PREFS_FILE_NAME });
      return this.pref;
    } catch (_err) {
      return null;
    }
  }

  get(key: string, callback: (value: string) => void): void {
    const store = this.ensurePrefs();
    if (!store) {
      callback('');
      return;
    }
    try {
      const val = store.getSync(key, '') as string;
      callback(val ? val : '');
    } catch (_err) {
      callback('');
    }
  }

  set(key: string, value: string): void {
    const store = this.ensurePrefs();
    if (!store) {
      return;
    }
    try {
      store.putSync(key, value);
      store.flush();
    } catch (_err) {
    }
  }

  readStringSync(key: string): string {
    const store = this.ensurePrefs();
    if (!store) {
      return '';
    }
    try {
      const val = store.getSync(key, '') as string;
      return val ? val : '';
    } catch (_err) {
      return '';
    }
  }
}

class StageFileStoreAdapter implements FileStoreAdapter {
  unlink(uri: string): void {
    if (!uri) {
      return;
    }
    const localPath: string = uri.indexOf('file://') === 0 ? uri.slice(7) : uri;
    if (!localPath || localPath.indexOf('..') !== -1) {
      return;
    }
    try {
      if (fs.accessSync(localPath)) {
        fs.unlinkSync(localPath);
      }
    } catch (_err) {
    }
  }
}

class StageHapticsAdapter implements HapticsAdapter {
  short(): void {
    this.trigger(35);
  }

  confirm(): void {
    this.trigger(75);
  }

  private trigger(durationMs: number): void {
    if (!canIUse('SystemCapability.Sensors.MiscDevice')) {
      return;
    }
    try {
      const effect: vibrator.VibrateTime = {
        type: 'time',
        duration: durationMs
      };
      const attr: vibrator.VibrateAttribute = {
        id: 0,
        usage: 'touch'
      };
      vibrator.startVibration(effect, attr).catch((_e: BusinessError) => {});
    } catch (_err) {
    }
  }
}

class StageBrightnessAdapter implements BrightnessAdapter {
  private hostWindow: window.Window | null = null;

  setWindow(win: window.Window | null): void {
    this.hostWindow = win;
  }

  keepScreenOn(keep: boolean): void {
    if (!this.hostWindow) {
      return;
    }
    try {
      this.hostWindow.setWindowKeepScreenOn(keep, (_err: BusinessError) => {});
    } catch (_err) {
    }
  }
}

class StageFormCardSink implements FormCardSinkAdapter {
  private storage: StageStorageAdapter;

  constructor(storage: StageStorageAdapter) {
    this.storage = storage;
  }

  publishCardSnapshot(summary: FormCardSummary): void {
    const rawIds: string = this.storage.readStringSync(FORM_IDS_KEY);
    if (!rawIds) {
      return;
    }
    let ids: string[] = [];
    try {
      ids = JSON.parse(rawIds) as string[];
    } catch (_err) {
      return;
    }
    const binding = formBindingData.createFormBindingData(summary);
    for (let i = 0; i < ids.length; i++) {
      const id = ids[i];
      if (id) {
        formProvider.updateForm(id, binding).catch((_e: BusinessError) => {});
      }
    }
  }
}

export function rememberFormCardId(context: common.Context, formId: string, add: boolean): FormCardSummary {
  const store = new StageStorageAdapter(context);
  const rawIds: string = store.readStringSync(FORM_IDS_KEY);
  let ids: string[] = [];
  if (rawIds) {
    try {
      ids = JSON.parse(rawIds) as string[];
    } catch (_err) {
      ids = [];
    }
  }
  const next: string[] = [];
  for (let i = 0; i < ids.length; i++) {
    if (ids[i] && ids[i] !== formId) {
      next.push(ids[i]);
    }
  }
  if (add && formId) {
    next.push(formId);
  }
  store.set(FORM_IDS_KEY, JSON.stringify(next));

  const rawSummary: string = store.readStringSync(FORM_CARD_STORAGE_KEY);
  if (rawSummary) {
    try {
      return JSON.parse(rawSummary) as FormCardSummary;
    } catch (_err) {
    }
  }
  const fallback: FormCardSummary = {
    vehicleName: '腕上车控',
    heroValue: '—',
    heroUnit: '',
    motionText: '轻点打开车控座舱',
    motionDotColor: '#55d8c8',
    updatedText: '',
    hasVehicleData: false
  };
  return fallback;
}

export class PocketCarStageRuntime {
  private controller: GarageController;
  private transport: StageP2pTransport;
  private brightness: StageBrightnessAdapter;
  private renderListener: ((state: GarageViewState) => void) | null = null;

  constructor(context: common.UIAbilityContext) {
    const storage = new StageStorageAdapter(context);
    const fileStore = new StageFileStoreAdapter();
    const haptics = new StageHapticsAdapter();
    this.brightness = new StageBrightnessAdapter();
    const formSink = new StageFormCardSink(storage);
    const bridge = new StageBridgeImpl(context);

    let isSquareScreen: boolean = false;
    try {
      const disp: display.Display = display.getDefaultDisplaySync();
      if (disp && disp.width > 0 && disp.height > 0 && Math.abs(disp.width - disp.height) > 24) {
        isSquareScreen = true;
      }
    } catch (_err) {
    }

    let ctrlRef: GarageController | null = null;
    const hooks: StageTransportHooks = {
      onConnectionChange: (online: boolean): void => {
        if (ctrlRef) {
          ctrlRef.onConnectionChange(online);
        }
      },
      onMessage: (rawJson: string): void => {
        if (ctrlRef) {
          ctrlRef.onPhoneMessage(rawJson);
        }
      },
      onFileReceived: (fileName: string, fileUri: string): void => {
        if (ctrlRef) {
          ctrlRef.onFileReceived(fileName, fileUri);
        }
      }
    };

    this.transport = createHuaweiStageP2pTransport({
      bridge: bridge,
      hooks: hooks
    });

    this.controller = createGarageController({
      transport: this.transport,
      storage: storage,
      fileStore: fileStore,
      formCardSink: formSink,
      haptics: haptics,
      brightness: this.brightness,
      deviceType: isSquareScreen ? 'watch-square' : 'watch-round',
      appVersion: '0.1.0',
      appVersionCode: 1000100,
      onRender: (state: GarageViewState): void => {
        if (this.renderListener) {
          this.renderListener(state);
        }
      }
    });
    ctrlRef = this.controller;
  }

  attachWindow(win: window.Window | null): void {
    this.brightness.setWindow(win);
  }

  setRenderListener(listener: ((state: GarageViewState) => void) | null): void {
    this.renderListener = listener;
    if (listener) {
      listener(this.controller.getState());
    }
  }

  getController(): GarageController {
    return this.controller;
  }
}

let activeRuntimeInstance: PocketCarStageRuntime | null = null;

export function getOrCreateStageRuntime(context: common.UIAbilityContext): PocketCarStageRuntime {
  if (!activeRuntimeInstance) {
    activeRuntimeInstance = new PocketCarStageRuntime(context);
  }
  return activeRuntimeInstance;
}

export function getActiveStageRuntime(): PocketCarStageRuntime | null {
  return activeRuntimeInstance;
}

export function destroyActiveStageRuntime(): void {
  if (activeRuntimeInstance) {
    activeRuntimeInstance.getController().onDestroy();
    activeRuntimeInstance = null;
  }
}
