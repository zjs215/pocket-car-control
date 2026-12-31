# 仅保留 libadb-android-bc 中通过反射调用的 PRNG JCA Provider 注册入口，允许 R8 内联优化其余类并剔除调试日志
-keep class io.github.muntashirakon.adb.PRNGFixes$* { *; }
-dontwarn io.github.muntashirakon.adb.**

# dadb (Apache-2.0 免守护直连 ADB) 与 Okio 在桌面 JVM 可选类上的静态引用忽略告警
-dontwarn dadb.**
-dontwarn okio.**

# 忽略 BouncyCastle 未使用的桌面端可选 JNDI/JSSE 类告警，交由 R8 按可达路径精简
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**

# 安全红线：彻底剥离 Release 包中的 Log.v / Log.d / Log.i 调用（特别是消除第三方库 PairingConnectionCtx
# 在无线配对握手阶段通过 Log.d 打印 PeerInfo 字节的行为，确保任何密钥材料或配对信息不落入 logcat）
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# 保留历史兼容组件别名入口
-keep public class com.garage.bandcontrol.** { *; }

# 保留行号与脱敏源文件名以便崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-dontwarn rikka.shizuku.**
