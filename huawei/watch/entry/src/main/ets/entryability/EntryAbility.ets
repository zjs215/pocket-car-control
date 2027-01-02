import { AbilityConstant, UIAbility, Want } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { BusinessError } from '@kit.BasicServicesKit';
import {
  PocketCarStageRuntime,
  destroyActiveStageRuntime,
  getOrCreateStageRuntime
} from '../lib/StageRuntimeBridge';

export default class EntryAbility extends UIAbility {
  private runtime: PocketCarStageRuntime | null = null;

  onCreate(_want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    this.runtime = getOrCreateStageRuntime(this.context);
  }

  onNewWant(_want: Want, _launchParam: AbilityConstant.LaunchParam): void {
    if (!this.runtime) {
      this.runtime = getOrCreateStageRuntime(this.context);
    }
    this.runtime.getController().onShow();
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    if (!this.runtime) {
      this.runtime = getOrCreateStageRuntime(this.context);
    }
    const rt = this.runtime;
    window.getLastWindow(this.context, (err: BusinessError, win: window.Window) => {
      if (!err || !err.code) {
        rt.attachWindow(win);
      }
    });
    windowStage.loadContent('pages/Index', (_err: BusinessError) => {});
  }

  onForeground(): void {
    if (this.runtime) {
      this.runtime.getController().onShow();
    }
  }

  onBackground(): void {
    if (this.runtime) {
      this.runtime.getController().onHide();
    }
  }

  onWindowStageDestroy(): void {
    if (this.runtime) {
      this.runtime.attachWindow(null);
    }
  }

  onDestroy(): void {
    destroyActiveStageRuntime();
    this.runtime = null;
  }
}
