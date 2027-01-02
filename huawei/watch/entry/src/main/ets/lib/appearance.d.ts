export interface OnlineThemeDescriptor {
  id: string;
  version: number;
  title: string;
}

export interface ThemeConfigDescriptor {
  themeId: string;
  mode: string;
  variant: string;
  dayStartMinute: number;
  nightStartMinute: number;
  online: OnlineThemeDescriptor | null;
}

export interface SlotTileModel {
  id: string;
  label: string;
  icon: string;
  ready: boolean;
  active: boolean;
}

export interface SlotRowModel {
  id: string;
  rowIndex: number;
  isLower: boolean;
  isSingleRow: boolean;
  isTrio: boolean;
  isSingleTile: boolean;
  tiles: SlotTileModel[];
}

export declare const THEME_SCENES: string[][];
export declare const THEME_IDS: string[];
export declare const CLASSIC_THEME: ThemeConfigDescriptor;

export declare function validThemeToken(token: string): boolean;
export declare function readOnlineTheme(value: object | null): OnlineThemeDescriptor | null;
export declare function sameOnlineTheme(left: OnlineThemeDescriptor | null, right: OnlineThemeDescriptor | null): boolean;
export declare function onlineThemeFileName(onlineTheme: OnlineThemeDescriptor | null, variant: string): string;
export declare function carImageFileName(hash: string): string;
export declare function themeNameById(themeId: string): string;
export declare function readThemeConfig(value: object | null): ThemeConfigDescriptor | null;
export declare function resolveThemeVariant(config: ThemeConfigDescriptor | null, nowDate?: Date): string;
export declare function resolveThemeArt(
  config: ThemeConfigDescriptor | null,
  variant: string,
  isRound: boolean,
  onlineUriResolver?: (online: OnlineThemeDescriptor, variant: string) => string
): string;
export declare function describeThemeSummary(
  followPhone: boolean,
  activeConfig: ThemeConfigDescriptor | null,
  variant: string
): string;
export declare function resolveActionIcon(
  action: string,
  direction: string,
  lynkLabel: string,
  dedicatedUnlock: boolean,
  themeDay: boolean
): string;
export declare function resolveConfirmIcon(
  action: string,
  direction: string,
  lynkLabel: string,
  dedicatedUnlock: boolean,
  themeDay: boolean
): string;
export declare function resolveMotionDot(motion: string, themeDay: boolean): string;
export declare function groupSlotRows(slots: SlotTileModel[]): SlotRowModel[];
