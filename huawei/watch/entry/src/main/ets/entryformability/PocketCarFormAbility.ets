import { Want } from '@kit.AbilityKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { FormExtensionAbility, formBindingData, formInfo, formProvider } from '@kit.FormKit';
import { rememberFormCardId } from '../lib/StageRuntimeBridge';

export default class PocketCarFormAbility extends FormExtensionAbility {
  onAddForm(want: Want): formBindingData.FormBindingData {
    let formId: string = '';
    if (want.parameters && want.parameters[formInfo.FormParam.IDENTITY_KEY] !== undefined) {
      formId = String(want.parameters[formInfo.FormParam.IDENTITY_KEY]);
    }
    const snapshot = rememberFormCardId(this.context, formId, true);
    return formBindingData.createFormBindingData(snapshot);
  }

  onUpdateForm(formId: string): void {
    const snapshot = rememberFormCardId(this.context, formId, true);
    const binding = formBindingData.createFormBindingData(snapshot);
    formProvider.updateForm(formId, binding).catch((_e: BusinessError) => {});
  }

  onRemoveForm(formId: string): void {
    rememberFormCardId(this.context, formId, false);
  }

  onAcquireFormState(_want: Want): formInfo.FormState {
    return formInfo.FormState.READY;
  }
}
