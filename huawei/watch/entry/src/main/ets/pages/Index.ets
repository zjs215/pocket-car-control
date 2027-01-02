import { common } from '@kit.AbilityKit';
import { KeyCode } from '@kit.InputKit';
import { SlotRowModel, SlotTileModel } from '../lib/appearance';
import {
  EnergyBarItem,
  GarageController,
  GarageViewState,
  ThemeSceneOption,
  VehicleRosterItem
} from '../lib/garage-controller';
import { getActiveStageRuntime, getOrCreateStageRuntime } from '../lib/StageRuntimeBridge';

@Entry
@Component
struct Index {
  @State isRound: boolean = true;
  @State themeDay: boolean = false;
  @State themeArt: string = '';
  @State themeSummary: string = '跟随手机 · 经典';
  @State followPhoneTheme: boolean = true;
  @State activeThemeId: string = 'classic';
  @State activeThemeMode: string = 'schedule';
  @State activeThemeVariant: string = 'night';
  @State themeScenes: ThemeSceneOption[] = [];
  @State showCarImage: boolean = false;
  @State carImage: string = '';
  @State showTitle: boolean = true;
  @State showSettings: boolean = true;
  @State vehicleTitleDisplay: string = '我的座驾';
  @State canSwitchVehicles: boolean = false;
  @State vehicles: VehicleRosterItem[] = [];
  @State vehicleId: string = '';
  @State vehiclePickerOpen: boolean = false;
  @State connectionText: string = '等待连接';
  @State motionText: string = '';
  @State motionDotColor: string = '#8999a6';
  @State heroValue: string = '—';
  @State heroUnit: string = '';
  @State heroCompact: boolean = false;
  @State energyItems: EnergyBarItem[] = [];
  @State updatedText: string = '点此连接刷新';
  @State isCached: boolean = false;
  @State refreshing: boolean = false;
  @State hasVehicleData: boolean = false;
  @State needsSetupCard: boolean = true;
  @State setupTitle: string = '待连接手机端';
  @State setupHint: string = '请在手机「口袋车控 → 穿戴设备」选择华为手表并完成授权';
  @State setupActionLabel: string = '刷新连接状态';
  @State useTwoPage: boolean = false;
  @State watchPage: number = 0;
  @State slotRows: SlotRowModel[] = [];
  @State holdingAction: string = '';
  @State holdProgress: number = 0;
  @State waitingUnlockCancelable: boolean = false;
  @State confirmVisible: boolean = false;
  @State confirmIcon: string = 'icons/night/settings.png';
  @State confirmTitle: string = '';
  @State confirmBody: string = '';
  @State executing: boolean = false;
  @State toastText: string = '';
  @State settingsOpen: boolean = false;
  @State themeEditorOpen: boolean = false;
  @State hapticsEnabled: boolean = true;
  @State longPressEnabled: boolean = false;
  @State fingerprintMode: string = 'auto';
  @State fingerprintLabel: string = '自动 · 安卓 v3';
  @State versionText: string = '腕上车控 · 鸿蒙 Stage';
  @State diagnosticLines: string[] = [];

  private controller: GarageController | null = null;

  aboutToAppear(): void {
    let runtime = getActiveStageRuntime();
    if (!runtime) {
      const ctx = this.getUIContext().getHostContext() as common.UIAbilityContext;
      runtime = getOrCreateStageRuntime(ctx);
    }
    this.controller = runtime.getController();
    runtime.setRenderListener((s: GarageViewState): void => {
      this.syncState(s);
    });
    this.controller.onShow();
    try {
      this.getUIContext().getFocusController().activate(true, false);
    } catch (_err) {
    }
  }

  aboutToDisappear(): void {
    const runtime = getActiveStageRuntime();
    if (runtime) {
      runtime.setRenderListener(null);
    }
    try {
      this.getUIContext().getFocusController().activate(false);
    } catch (_err) {
    }
  }

  private syncState(s: GarageViewState): void {
    this.isRound = s.isRound;
    this.themeDay = s.themeDay;
    this.themeArt = s.themeArt;
    this.themeSummary = s.themeSummary;
    this.followPhoneTheme = s.followPhoneTheme;
    this.activeThemeId = s.activeThemeId;
    this.activeThemeMode = s.activeThemeMode;
    this.activeThemeVariant = s.activeThemeVariant;
    this.themeScenes = s.themeScenes;
    this.showCarImage = s.showCarImage;
    this.carImage = s.carImage;
    this.showTitle = s.showTitle;
    this.showSettings = s.showSettings;
    this.vehicleTitleDisplay = s.vehicleTitleDisplay;
    this.canSwitchVehicles = s.canSwitchVehicles;
    this.vehicles = s.vehicles;
    this.vehicleId = s.vehicleId;
    this.vehiclePickerOpen = s.vehiclePickerOpen;
    this.connectionText = s.connectionText;
    this.motionText = s.motionDisplay ? s.motionDisplay : s.motion;
    this.motionDotColor = s.motionDotColor;
    this.heroValue = s.heroValue;
    this.heroUnit = s.heroUnit;
    this.heroCompact = s.heroCompact;
    this.energyItems = s.energyItems;
    this.updatedText = s.updatedText;
    this.isCached = s.isCached;
    this.refreshing = s.refreshing;
    this.hasVehicleData = s.hasVehicleData;
    this.needsSetupCard = s.needsSetupCard;
    this.setupTitle = s.setupTitle;
    this.setupHint = s.setupHint;
    this.setupActionLabel = s.setupActionLabel;
    this.useTwoPage = s.useTwoPage;
    this.watchPage = s.watchPage;
    this.slotRows = s.slotRows;
    this.holdingAction = s.holdingAction;
    this.holdProgress = s.holdProgress;
    this.waitingUnlockCancelable = s.waitingUnlockCancelable;
    const becameConfirmVisible: boolean = !this.confirmVisible && s.confirmVisible;
    this.confirmVisible = s.confirmVisible;
    this.confirmIcon = s.confirmIcon;
    this.confirmTitle = s.confirmTitle;
    this.confirmBody = s.confirmBody;
    this.executing = s.executing;
    this.toastText = s.toastText;
    this.settingsOpen = s.settingsOpen;
    this.themeEditorOpen = s.themeEditorOpen;
    this.hapticsEnabled = s.hapticsEnabled;
    this.longPressEnabled = s.longPressEnabled;
    this.fingerprintMode = s.fingerprintMode;
    this.fingerprintLabel = s.fingerprintLabel;
    this.versionText = s.versionText;
    this.diagnosticLines = s.diagnosticLines;
    if (becameConfirmVisible) {
      try {
        this.getUIContext().getFocusController().requestFocus('pcc_confirm_primary_btn');
      } catch (_err) {
      }
    }
  }

  private resolveAsset(src: string): ResourceStr {
    if (src.indexOf('file://') === 0) {
      return src;
    }
    return $rawfile(src);
  }

  private statusSummaryLine(): string {
    if (this.motionText.length > 0) {
      return this.motionText + ' · ' + this.connectionText;
    }
    return this.connectionText;
  }

  private updatedSummaryLine(): string {
    if (this.refreshing) {
      return '正在同步手机车况…';
    }
    if (this.isCached && this.updatedText.indexOf('缓存') === -1) {
      return '缓存 · ' + this.updatedText;
    }
    return this.updatedText;
  }

  private showCockpitCard(): boolean {
    if (!this.hasVehicleData && this.needsSetupCard) {
      return false;
    }
    return !this.useTwoPage || this.watchPage === 0;
  }

  private showControlSlots(): boolean {
    if (!this.hasVehicleData && this.needsSetupCard) {
      return false;
    }
    return !this.useTwoPage || this.watchPage === 1;
  }

  @Builder
  private buildMainCockpit() {
    List({ space: 8 }) {
      ListItem() {
        Column({ space: 4 }) {
          if (this.showTitle) {
            Row({ space: 4 }) {
              Text(this.vehicleTitleDisplay)
                .fontSize(15)
                .fontWeight(FontWeight.Bold)
                .fontColor(this.themeDay ? '#10202d' : '#f2f7fb')
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
              if (this.canSwitchVehicles) {
                Text('切车 ›')
                  .fontSize(11)
                  .fontColor('#1f8a70')
                  .fontWeight(FontWeight.Medium)
              }
            }
            .onClick(() => {
              if (this.controller && this.canSwitchVehicles) {
                this.controller.openVehiclePicker();
              }
            })
          }

          Row({ space: 5 }) {
            Circle({ width: 7, height: 7 })
              .fill(this.motionDotColor)
            Text(this.statusSummaryLine())
              .fontSize(11)
              .fontColor(this.themeDay ? '#485e70' : '#96a9b8')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
          .onClick(() => {
            if (this.controller) {
              this.controller.tapRefresh();
            }
          })
        }
        .width('100%')
        .alignItems(this.isRound ? HorizontalAlign.Center : HorizontalAlign.Start)
      }

      if (!this.hasVehicleData && this.needsSetupCard) {
        ListItem() {
          Column({ space: 6 }) {
            Text(this.setupTitle)
              .fontSize(14)
              .fontWeight(FontWeight.Bold)
              .fontColor(this.themeDay ? '#10202d' : '#f2f7fb')
              .textAlign(TextAlign.Center)
            Text(this.setupHint)
              .fontSize(11)
              .fontColor(this.themeDay ? '#485e70' : '#96a9b8')
              .textAlign(TextAlign.Center)
            Button(this.setupActionLabel)
              .height(30)
              .fontSize(12)
              .backgroundColor('#1f8a70')
              .fontColor('#ffffff')
              .onClick(() => {
                if (this.controller) {
                  this.controller.tapEmptySetup();
                }
              })
          }
          .width('100%')
          .padding(12)
          .borderRadius(18)
          .backgroundColor(this.themeDay ? '#d9ffffff' : '#cc16222d')
        }
      }

      if (this.showCockpitCard()) {
        ListItem() {
          Column({ space: 5 }) {
            if (this.showCarImage && this.carImage.length > 0) {
              Image(this.resolveAsset(this.carImage))
                .width(136)
                .height(62)
                .objectFit(ImageFit.Contain)
            }
            Row({ space: 3 }) {
              Text(this.heroValue)
                .fontSize(this.heroCompact ? 26 : 32)
                .fontWeight(FontWeight.Bold)
                .fontColor(this.themeDay ? '#10202d' : '#f2f7fb')
              if (this.heroUnit.length > 0) {
                Text(this.heroUnit)
                  .fontSize(12)
                  .fontColor(this.themeDay ? '#485e70' : '#96a9b8')
                  .margin({ top: 8 })
              }
            }

            ForEach(this.energyItems, (bar: EnergyBarItem) => {
              Column({ space: 2 }) {
                Text(bar.text)
                  .fontSize(11)
                  .fontColor(this.themeDay ? '#485e70' : '#96a9b8')
                Progress({ value: bar.percent, total: 100, type: ProgressType.Linear })
                  .width(132)
                  .color(bar.kind === 'fuel' ? '#f0a84b' : '#2bc49a')
                  .backgroundColor('#33566d80')
              }
            }, (bar: EnergyBarItem, idx: number) => bar.kind + '_' + String(idx))

            Text(this.updatedSummaryLine())
              .fontSize(10)
              .fontColor(this.themeDay ? '#485e70' : '#96a9b8')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
          .width('100%')
          .alignItems(HorizontalAlign.Center)
          .padding({ top: 4, bottom: 4 })
          .onClick(() => {
            if (this.controller) {
              this.controller.tapRefresh();
            }
          })
        }
      }

      if (this.useTwoPage && this.hasVehicleData) {
        ListItem() {
          Row({ space: 8 }) {
            Button('车况')
              .height(26)
              .fontSize(11)
              .backgroundColor(this.watchPage === 0 ? '#1f8a70' : '#441c2a36')
              .fontColor('#ffffff')
              .onClick(() => {
                if (this.controller) {
                  this.controller.setWatchPage(0);
                }
              })
            Button('车控')
              .height(26)
              .fontSize(11)
              .backgroundColor(this.watchPage === 1 ? '#1f8a70' : '#441c2a36')
              .fontColor('#ffffff')
              .onClick(() => {
                if (this.controller) {
                  this.controller.setWatchPage(1);
                }
              })
          }
          .width('100%')
          .justifyContent(FlexAlign.Center)
        }
      }

      if (this.waitingUnlockCancelable) {
        ListItem() {
          Button('锁屏待续发 · 点此撤销')
            .width('100%')
            .height(32)
            .fontSize(11)
            .backgroundColor('#b85c19')
            .fontColor('#ffffff')
            .onClick(() => {
              if (this.controller) {
                this.controller.cancelWaitingUnlock();
              }
            })
        }
      }

      if (this.showControlSlots()) {
        ForEach(this.slotRows, (row: SlotRowModel) => {
          ListItem() {
            Row({ space: row.isTrio ? 4 : 6 }) {
              ForEach(row.tiles, (tile: SlotTileModel) => {
                Column({ space: 3 }) {
                  Image(this.resolveAsset(tile.icon))
                    .width(20)
                    .height(20)
                    .objectFit(ImageFit.Contain)
                  Text(tile.label)
                    .fontSize(11)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(tile.ready ? (this.themeDay ? '#10202d' : '#f2f7fb') : '#637584')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  if (this.holdingAction === tile.id) {
                    Text(String(this.holdProgress) + '%')
                      .fontSize(9)
                      .fontColor('#2bc49a')
                  }
                }
                .layoutWeight(1)
                .height(54)
                .justifyContent(FlexAlign.Center)
                .borderRadius(16)
                .borderWidth(tile.active ? 1.5 : 0)
                .borderColor('#2bc49a')
                .backgroundColor(tile.active ? '#cc1b5e4d' : (this.themeDay ? '#d9ffffff' : '#cc16222d'))
                .onClick(() => {
                  if (this.controller) {
                    this.controller.tapSlot(tile.id);
                  }
                })
                .onTouch((ev: TouchEvent) => {
                  if (!this.controller) {
                    return;
                  }
                  if (ev.type === TouchType.Down) {
                    this.controller.holdStart(tile.id);
                  } else if (ev.type === TouchType.Up || ev.type === TouchType.Cancel) {
                    this.controller.holdCancel();
                  }
                })
              }, (tile: SlotTileModel) => tile.id + '_' + tile.label + '_' + String(tile.active))
            }
            .width('100%')
          }
        }, (row: SlotRowModel) => row.id)
      }

      if (this.showSettings) {
        ListItem() {
          Row({ space: 5 }) {
            Image(this.resolveAsset(this.themeDay ? 'icons/day/settings.png' : 'icons/night/settings.png'))
              .width(14)
              .height(14)
            Text('穿戴设置与诊断')
              .fontSize(11)
              .fontColor(this.themeDay ? '#485e70' : '#96a9b8')
          }
          .padding({ left: 12, right: 12, top: 7, bottom: 7 })
          .borderRadius(16)
          .backgroundColor(this.themeDay ? '#d9ffffff' : '#cc16222d')
          .onClick(() => {
            if (this.controller) {
              this.controller.openSettings();
            }
          })
        }
        .width('100%')
      }
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
    .padding({
      left: this.isRound ? 26 : 12,
      right: this.isRound ? 26 : 12,
      top: this.isRound ? 20 : 12,
      bottom: this.isRound ? 28 : 14
    })
    .focusable(true)
    .defaultFocus(true)
    .onDigitalCrown((event: CrownEvent) => {
      if (this.controller && this.controller.onCrownRotate(event.degree)) {
        event.stopPropagation();
      }
    })
  }

  @Builder
  private buildSettingsSheet() {
    List({ space: 8 }) {
      ListItem() {
        Row() {
          Text('← 返回座舱')
            .fontSize(13)
            .fontWeight(FontWeight.Bold)
            .fontColor('#2bc49a')
            .onClick(() => {
              if (this.controller) {
                this.controller.closeSettings();
              }
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.Center)
      }

      if (this.vehicles.length > 1) {
        ListItem() {
          Column({ space: 5 }) {
            Text('切换座驾')
              .fontSize(11)
              .fontColor('#96a9b8')
            ForEach(this.vehicles, (v: VehicleRosterItem) => {
              Button(v.name + (v.metric ? (' · ' + v.metric) : ''))
                .width('100%')
                .height(32)
                .fontSize(11)
                .backgroundColor(v.id === this.vehicleId ? '#1f8a70' : '#243442')
                .fontColor('#ffffff')
                .onClick(() => {
                  if (this.controller) {
                    this.controller.selectVehicle(v.id);
                    this.controller.closeSettings();
                  }
                })
            }, (v: VehicleRosterItem) => v.id)
          }
          .width('100%')
        }
      }

      ListItem() {
        Column({ space: 5 }) {
          Text('表盘主题 · ' + this.themeSummary)
            .fontSize(11)
            .fontColor('#96a9b8')
          Button(this.followPhoneTheme ? '✓ 跟随手机主题' : '切换为跟随手机主题')
            .width('100%')
            .height(30)
            .fontSize(11)
            .backgroundColor(this.followPhoneTheme ? '#1f8a70' : '#243442')
            .onClick(() => {
              if (this.controller) {
                this.controller.selectThemeSource(true, this.activeThemeId);
              }
            })
          ForEach(this.themeScenes, (sc: ThemeSceneOption) => {
            Button(sc.name)
              .width('100%')
              .height(28)
              .fontSize(11)
              .backgroundColor(!this.followPhoneTheme && this.activeThemeId === sc.id ? '#1f8a70' : '#1b2834')
              .onClick(() => {
                if (this.controller) {
                  this.controller.selectThemeSource(false, sc.id);
                }
              })
          }, (sc: ThemeSceneOption) => sc.id)
        }
        .width('100%')
      }

      ListItem() {
        Column({ space: 6 }) {
          Button(this.useTwoPage ? '双页布局：已开启' : '双页布局：单页直达')
            .width('100%')
            .height(30)
            .fontSize(11)
            .backgroundColor(this.useTwoPage ? '#1f8a70' : '#243442')
            .onClick(() => {
              if (this.controller) {
                this.controller.setTwoPageEnabled(!this.useTwoPage);
              }
            })
          Button(this.longPressEnabled ? '长按直控：已开启' : '长按直控：已关闭')
            .width('100%')
            .height(30)
            .fontSize(11)
            .backgroundColor(this.longPressEnabled ? '#1f8a70' : '#243442')
            .onClick(() => {
              if (this.controller) {
                this.controller.setLongPressEnabled(!this.longPressEnabled);
              }
            })
          Button(this.hapticsEnabled ? '腕上振感：已开启' : '腕上振感：已关闭')
            .width('100%')
            .height(30)
            .fontSize(11)
            .backgroundColor(this.hapticsEnabled ? '#1f8a70' : '#243442')
            .onClick(() => {
              if (this.controller) {
                this.controller.setHapticsEnabled(!this.hapticsEnabled);
              }
            })
        }
        .width('100%')
      }

      ListItem() {
        Column({ space: 5 }) {
          Text('对端手机凭据 · ' + this.fingerprintLabel)
            .fontSize(11)
            .fontColor('#96a9b8')
          Row({ space: 4 }) {
            Button('自动')
              .layoutWeight(1)
              .height(28)
              .fontSize(10)
              .backgroundColor(this.fingerprintMode === 'auto' ? '#1f8a70' : '#243442')
              .onClick(() => {
                if (this.controller) this.controller.setFingerprintMode('auto');
              })
            Button('安卓v3')
              .layoutWeight(1)
              .height(28)
              .fontSize(10)
              .backgroundColor(this.fingerprintMode === 'v3' ? '#1f8a70' : '#243442')
              .onClick(() => {
                if (this.controller) this.controller.setFingerprintMode('v3');
              })
          }
          .width('100%')
          Row({ space: 4 }) {
            Button('安卓旧版')
              .layoutWeight(1)
              .height(28)
              .fontSize(10)
              .backgroundColor(this.fingerprintMode === 'legacy' ? '#1f8a70' : '#243442')
              .onClick(() => {
                if (this.controller) this.controller.setFingerprintMode('legacy');
              })
            Button('鸿蒙AGC')
              .layoutWeight(1)
              .height(28)
              .fontSize(10)
              .backgroundColor(this.fingerprintMode === 'agc' ? '#1f8a70' : '#243442')
              .onClick(() => {
                if (this.controller) this.controller.setFingerprintMode('agc');
              })
          }
          .width('100%')
          Button('重新扫描并握手手机')
            .width('100%')
            .height(30)
            .fontSize(11)
            .backgroundColor('#255c7d')
            .onClick(() => {
              if (this.controller) this.controller.reconnectNow();
            })
        }
        .width('100%')
      }

      ListItem() {
        Column({ space: 3 }) {
          Text(this.versionText)
            .fontSize(10)
            .fontColor('#7b90a0')
          ForEach(this.diagnosticLines, (line: string, idx: number) => {
            Text(line)
              .fontSize(9)
              .fontColor('#6b7f8e')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }, (line: string, idx: number) => String(idx) + '_' + line)
        }
        .width('100%')
        .alignItems(HorizontalAlign.Center)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#091119')
    .scrollBar(BarState.Off)
    .padding({
      left: this.isRound ? 26 : 12,
      right: this.isRound ? 26 : 12,
      top: this.isRound ? 22 : 12,
      bottom: this.isRound ? 32 : 16
    })
  }

  build() {
    Stack() {
      if (this.themeArt.length > 0 && !this.settingsOpen) {
        Image(this.resolveAsset(this.themeArt))
          .width('100%')
          .height('100%')
          .objectFit(ImageFit.Cover)
        Column()
          .width('100%')
          .height('100%')
          .backgroundColor(this.themeDay ? '#66eef5fa' : '#88081018')
      }

      if (this.settingsOpen) {
        this.buildSettingsSheet()
      } else {
        this.buildMainCockpit()
      }

      if (this.vehiclePickerOpen) {
        Column({ space: 6 }) {
          Text('选择座驾')
            .fontSize(14)
            .fontWeight(FontWeight.Bold)
            .fontColor('#f2f7fb')
          ForEach(this.vehicles, (v: VehicleRosterItem) => {
            Button(v.name + (v.metric ? (' · ' + v.metric) : ''))
              .width('100%')
              .height(32)
              .fontSize(12)
              .backgroundColor(v.id === this.vehicleId ? '#1f8a70' : '#243442')
              .onClick(() => {
                if (this.controller) {
                  this.controller.selectVehicle(v.id);
                }
              })
          }, (v: VehicleRosterItem) => v.id)
          Button('关闭')
            .width('100%')
            .height(28)
            .fontSize(11)
            .backgroundColor('#334452')
            .onClick(() => {
              if (this.controller) {
                this.controller.closeVehiclePicker();
              }
            })
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .padding({ left: 28, right: 28 })
        .backgroundColor('#eb091119')
      }

      if (this.confirmVisible) {
        Column({ space: 8 }) {
          Image(this.resolveAsset(this.confirmIcon))
            .width(28)
            .height(28)
            .objectFit(ImageFit.Contain)
          Text(this.confirmTitle)
            .fontSize(15)
            .fontWeight(FontWeight.Bold)
            .fontColor('#ffffff')
            .textAlign(TextAlign.Center)
          Text(this.confirmBody)
            .fontSize(11)
            .fontColor('#9fb2c1')
            .textAlign(TextAlign.Center)
            .maxLines(3)
          Row({ space: 8 }) {
            Button('取消')
              .layoutWeight(1)
              .height(34)
              .fontSize(12)
              .backgroundColor('#2c3d4b')
              .fontColor('#d7e2ea')
              .onClick(() => {
                if (this.controller) {
                  this.controller.dismissConfirm();
                }
              })
            Button(this.executing ? '发送中' : '确认')
              .id('pcc_confirm_primary_btn')
              .layoutWeight(1)
              .height(34)
              .fontSize(12)
              .backgroundColor('#1f8a70')
              .fontColor('#ffffff')
              .focusable(true)
              .onKeyEvent((event: KeyEvent) => {
                if (event.keyCode === KeyCode.KEYCODE_ENTER && event.type === KeyType.Down) {
                  if (this.controller) {
                    this.controller.onSmartGestureConfirm();
                  }
                }
              })
              .onClick(() => {
                if (this.controller) {
                  this.controller.confirmExecute();
                }
              })
          }
          .width('100%')
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .padding({ left: 28, right: 28 })
        .backgroundColor('#ee081018')
      }

      if (this.toastText.length > 0) {
        Column() {
          Text(this.toastText)
            .fontSize(11)
            .fontColor('#ffffff')
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(14)
            .backgroundColor('#dd162430')
            .maxLines(2)
            .textAlign(TextAlign.Center)
        }
        .width('100%')
        .position({ x: 0, y: 14 })
        .alignItems(HorizontalAlign.Center)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.themeDay ? '#e9f1f7' : '#091119')
  }
}
