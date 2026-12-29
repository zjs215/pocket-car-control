# 保留历史兼容组件别名入口
-keep public class com.garage.watchcontrol.** { *; }
-keep public class com.garage.bandcontrol.** { *; }

# 保留行号与脱敏源文件名以便崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留手表端自更新安装结果与覆盖替换广播接收器
-keep public class com.otrong.carcontrol.watch.WatchUpdateReceiver {
    public <init>();
    public void onReceive(android.content.Context, android.content.Intent);
}
