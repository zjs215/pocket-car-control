# 保留小米穿戴本地 AAR 全部公开/回调接口、AIDL Stub 与内部实现类
-keep class com.xiaomi.xms.wearable.** { *; }
-dontwarn com.xiaomi.xms.wearable.**

# 保留华为 Wear Engine P2P / Auth / Device / Monitor / AIDL 核心类，允许 R8 裁剪未使用的 sensor / ota / notify 包
-keep class com.huawei.wearengine.HiWear { *; }
-keep class com.huawei.wearengine.WearEngine** { *; }
-keep class com.huawei.wearengine.ClientHubActivity { *; }
-keep class com.huawei.wearengine.ClientToken { *; }
-keep class com.huawei.wearengine.Parcelable { *; }
-keep class com.huawei.wearengine.auth.** { *; }
-keep class com.huawei.wearengine.client.** { *; }
-keep class com.huawei.wearengine.common.** { *; }
-keep class com.huawei.wearengine.connect.** { *; }
-keep class com.huawei.wearengine.device.** { *; }
-keep class com.huawei.wearengine.monitor.** { *; }
-keep class com.huawei.wearengine.p2p.** { *; }
-keep class com.huawei.wearengine.utils.** { *; }
-keep class com.huawei.hmf.tasks.** { *; }
-dontwarn com.huawei.wearengine.**
-dontwarn com.huawei.hmf.tasks.**

# 保留历史兼容组件别名与通知监听、快捷磁贴子类（Manifest 直接引用）
-keep public class com.garage.bandcontrol.** { *; }
-keep public class com.otrong.carcontrol.phone.QuickTiles$* { *; }

# 保留可插拔停车位 OCR 提供方接口（按需加载离线引擎桥接兼容）
-keep public interface com.otrong.carcontrol.phone.ParkingOcrProvider { *; }

# 保留行号与脱敏源文件名以便崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Shizuku creates this service by class name in the shell process.
-keep public class com.otrong.carcontrol.phone.JumpDisplayService { *; }
-keep class com.otrong.carcontrol.phone.IJump* { *; }
-keep public class com.otrong.carcontrol.phone.TripSupportService { *; }
-keep class com.otrong.carcontrol.phone.ITripSupport* { *; }
-keep public class com.otrong.carcontrol.phone.XiaomiRearHostShellService { *; }
-keep class com.otrong.carcontrol.phone.IRearHostShell* { *; }

# 小米背屏后摄人脸识别独立进程服务与 MAML ContentProvider
-keep public class com.otrong.carcontrol.phone.XiaomiRearTrustFaceService { *; }
-keep class com.otrong.carcontrol.phone.IRearTrustFace* { *; }
-keep public class com.otrong.carcontrol.phone.XiaomiRearContentProvider { *; }
