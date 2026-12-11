# SQLCipher JNI and the app's Room entities. Generated Room code does not need
# a blanket keep on androidx.room or WorkManager.
-keep class net.zetetic.sqlcipher.** { *; }
-keep class com.pirlruc.medsilo.data.local.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**

# ML Kit finds its components reflectively through ComponentRegistrar classes. The AARs keep
# the classes but, under R8 full mode, not their no-arg constructors, so MlKitInitProvider
# fails to register them and the first recognizer call throws a NullPointerException.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
