import { SlotRowModel, SlotTileModel } from './appearance';
import { StageP2pTransport } from './stage-p2p-transport';

export declare const SNAPSHOT_STORAGE_KEY: string;
export declare const PREFS_STORAGE_KEY: string;
export declare const FORM_CARD_STORAGE_KEY: string;
export declare const STATUS_POLL_MS: number;
export declare const POST_EXECUTE_SYNC_MS: number;
export declare const TOAST_DURATION_MS: number;
export declare const MAX_CACHED_CAR_IMAGES: number;
export declare const MAX_CACHED_ONLINE_THEMES: number;

export interface ThemeSceneOption {
  id: string;
  name: string;
}

export interface VehicleRosterItem {
  id: string;
  name: string;
  type: string;
  brand: string;
  metric: string;
  selected?: boolean;
}

export interface EnergyBarItem {
  kind: string;
  text: string;
  percent: number;
}

export interface FormCardSummary {
  vehicleName: string;
  heroValue: string;
  heroUnit: string;
  motionText: string;
  motionDotColor: string;
  updatedText: string;
  hasVehicleData: boolean;
}

export interface GarageViewState {
  isRound: boolean;
  lite: boolean;
  useTwoPage: boolean;
  watchPage: number;
  themeArt: string;
  themeDay: boolean;
  themeIconDir: string;
  themeSummary: string;
  followPhoneTheme: boolean;
  activeThemeId: string;
  activeThemeMode: string;
  activeThemeVariant: string;
  themeScenes: ThemeSceneOption[];
  carImage: string;
  roundCarImage: string;
  showCarImage: boolean;
  showTitle: boolean;
  showSettings: boolean;
  textScale: string;
  vehicleId: string;
  vehicleType: string;
  vehicleGuard: string;
  vehicles: VehicleRosterItem[];
  canSwitchVehicles: boolean;
  vehicleName: string;
  vehicleTitleDisplay: string;
  vehicleSwitchSummary: string;
  vehiclePickerOpen: boolean;
  switchingVehicleId: string;
  connectionText: string;
  connectionOnline: boolean;
  heroValue: string;
  heroUnit: string;
  heroCompact: boolean;
  motion: string;
  motionDisplay: string;
  motionDotColor: string;
  photoMotionDotColor: string;
  energyItems: EnergyBarItem[];
  updatedText: string;
  isCached: boolean;
  refreshing: boolean;
  slots: SlotTileModel[];
  slotRows: SlotRowModel[];
  hasVehicleData: boolean;
  canOpenPhoneSetup: boolean;
  needsSetupCard: boolean;
  emptyText: string;
  emptySubText: string;
  setupTitle: string;
  setupHint: string;
  setupActionLabel: string;
  holdingAction: string;
  holdProgress: number;
  confirmVisible: boolean;
  confirmAction: string;
  confirmActionLabel: string;
  confirmIcon: string;
  confirmToken: string;
  confirmTitle: string;
  confirmBody: string;
  waitingUnlockCancelable: boolean;
  executing: boolean;
  toastText: string;
  settingsOpen: boolean;
  themeEditorOpen: boolean;
  hapticsEnabled: boolean;
  longPressEnabled: boolean;
  fingerprintMode: string;
  fingerprintLabel: string;
  versionText: string;
  diagnosticLines: string[];
}

export interface KeyValueStorageAdapter {
  get(key: string, callback: (value: string) => void): void;
  set(key: string, value: string): void;
}

export interface FileStoreAdapter {
  unlink(uri: string): void;
}

export interface HapticsAdapter {
  short(): void;
  confirm(): void;
}

export interface BrightnessAdapter {
  keepScreenOn(keep: boolean): void;
}

export interface FormCardSinkAdapter {
  publishCardSnapshot(summary: FormCardSummary): void;
}

export interface GarageControllerOptions {
  transport: StageP2pTransport | null;
  storage?: KeyValueStorageAdapter | null;
  fileStore?: FileStoreAdapter | null;
  formCardSink?: FormCardSinkAdapter | null;
  haptics?: HapticsAdapter | null;
  brightness?: BrightnessAdapter | null;
  deviceType?: string;
  appVersion?: string;
  appVersionCode?: number;
  onRender?: (state: GarageViewState) => void;
  now?: () => number;
  nowDate?: () => Date;
}

export interface GarageController {
  onShow(): void;
  onHide(): void;
  onDestroy(): void;
  onPhoneMessage(rawText: string): void;
  onFileReceived(fileName: string, fileUri: string): void;
  onConnectionChange(isOnline: boolean): void;
  setDeviceType(deviceType: string): void;
  tapRefresh(): void;
  tapEmptySetup(): void;
  openVehiclePicker(): void;
  closeVehiclePicker(): void;
  selectVehicle(vehicleId: string): void;
  cycleNextVehicle(): void;
  tapSlot(actionId: string): void;
  holdStart(actionId: string): void;
  holdCancel(): void;
  confirmExecute(): void;
  cancelWaitingUnlock(): void;
  dismissConfirm(): void;
  setWatchPage(page: number): void;
  openSettings(): void;
  closeSettings(): void;
  openThemeEditor(): void;
  closeThemeEditor(): void;
  selectThemeSource(followPhone: boolean, sceneId: string): void;
  selectLocalThemeMode(mode: string, variant: string): void;
  setHapticsEnabled(enabled: boolean): void;
  setLongPressEnabled(enabled: boolean): void;
  setTwoPageEnabled(enabled: boolean): void;
  setFingerprintMode(mode: string, customCredential?: string): void;
  reconnectNow(): void;
  onCrownRotate(degreeDelta: number): boolean;
  onSmartGestureConfirm(): boolean;
  getFormCardSummary(): FormCardSummary;
  getState(): GarageViewState;
}

export declare function createGarageController(options: GarageControllerOptions): GarageController;
