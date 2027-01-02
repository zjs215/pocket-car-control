export declare const PEER_PHONE_PACKAGE: string;
export declare const DEFAULT_HARMONY_PHONE_APP_ID: string;
export declare const PHONE_CERT_SHA256_V3: string;
export declare const PHONE_CERT_SHA256_LEGACY: string;
export declare const P2P_RESULT_REMOTE_START_FAIL: number;
export declare const P2P_RESULT_COMM_FAIL: number;
export declare const P2P_RESULT_COMM_SUCCESS: number;
export declare const FINGERPRINT_MODE_AUTO: string;
export declare const FINGERPRINT_MODE_V3: string;
export declare const FINGERPRINT_MODE_LEGACY: string;
export declare const FINGERPRINT_MODE_AGC: string;
export declare const FINGERPRINT_MODE_CUSTOM: string;

export interface ConnectedPeerDevice {
  randomId: string;
  name?: string;
}

export interface StageWearEngineBridge {
  getConnectedDevices(): Promise<ConnectedPeerDevice[]>;
  isRemoteAppInstalled?(randomId: string, bundleName: string): Promise<boolean>;
  registerMessageReceiver(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    callback: (content: Uint8Array) => void
  ): Promise<void>;
  unregisterMessageReceiver(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    callback: (content: Uint8Array) => void
  ): Promise<void>;
  registerFileReceiver?(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    callback: (received: object) => void
  ): Promise<void>;
  unregisterFileReceiver?(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    callback: (received: object) => void
  ): Promise<void>;
  sendMessage(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    content: Uint8Array
  ): Promise<number>;
  startRemoteApp?(
    randomId: string,
    bundleName: string,
    fingerprint: string,
    isHarmonyPeer: boolean
  ): Promise<number>;
  persistReceivedFile?(received: object, safeFileName: string): string;
  closeRawReceivedFile?(received: object): void;
  onServiceDie?(callback: () => void): void;
  offServiceDie?(callback: () => void): void;
}

export interface StageTransportHooks {
  onConnectionChange?: (online: boolean) => void;
  onMessage?: (rawJson: string) => void;
  onFileReceived?: (fileName: string, fileUri: string) => void;
  onFingerprintChanged?: (mode: string, label: string) => void;
}

export interface StageP2pTransportOptions {
  bridge: StageWearEngineBridge | null;
  hooks?: StageTransportHooks;
  peerPackage?: string;
  harmonyAgcAppId?: string;
  commSuccessCode?: number;
  now?: () => number;
}

export interface StageP2pTransport {
  start(): Promise<boolean>;
  resumeForeground(): boolean;
  prepareExit(): void;
  close(): Promise<void>;
  sendJson(payload: object | string): boolean;
  notifyRequestTimeout(): boolean;
  setFingerprintConfig(mode: string, customCredential?: string): void;
  fingerprintMode(): string;
  customFingerprint(): string;
  activeFingerprint(): string;
  activeFingerprintLabel(): string;
  isServiceReady(): boolean;
  isOnline(): boolean;
  lastError(): string;
  connectedPeerRandomId(): string;
}

export declare function normalizeSha256(raw: string): string;
export declare function normalizeAgcAppId(raw: string): string;
export declare function normalizeStagePeerCredential(raw: string): string;
export declare function extractSafeFileName(rawPath: string): string;
export declare function createHuaweiStageP2pTransport(options: StageP2pTransportOptions): StageP2pTransport;
