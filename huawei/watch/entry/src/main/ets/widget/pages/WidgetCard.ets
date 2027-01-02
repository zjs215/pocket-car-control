let cardStorage = new LocalStorage();

@Entry(cardStorage)
@Component
struct WidgetCard {
  @LocalStorageProp('vehicleName') vehicleName: string = '腕上车控';
  @LocalStorageProp('heroValue') heroValue: string = '—';
  @LocalStorageProp('heroUnit') heroUnit: string = '';
  @LocalStorageProp('motionText') motionText: string = '轻点打开车控座舱';
  @LocalStorageProp('motionDotColor') motionDotColor: string = '#55d8c8';

  build() {
    FormLink({
      action: 'router',
      abilityName: 'EntryAbility'
    }) {
      Column({ space: 4 }) {
        Row({ space: 5 }) {
          Circle({ width: 7, height: 7 })
            .fill(this.motionDotColor)
          Text(this.vehicleName)
            .fontSize(13)
            .fontWeight(FontWeight.Medium)
            .fontColor('#f2f7fb')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
        .width('100%')

        Row({ space: 3 }) {
          Text(this.heroValue)
            .fontSize(24)
            .fontWeight(FontWeight.Bold)
            .fontColor('#ffffff')
            .maxLines(1)
          if (this.heroUnit.length > 0) {
            Text(this.heroUnit)
              .fontSize(12)
              .fontColor('#96a9b8')
              .margin({ top: 6 })
          }
        }
        .width('100%')

        Text(this.motionText)
          .fontSize(11)
          .fontColor('#96a9b8')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
      }
      .width('100%')
      .height('100%')
      .padding({ left: 12, right: 12, top: 10, bottom: 10 })
      .justifyContent(FlexAlign.SpaceBetween)
      .backgroundColor('#111c26')
      .borderRadius(20)
    }
    .width('100%')
    .height('100%')
  }
}
