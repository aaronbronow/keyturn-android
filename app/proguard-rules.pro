# Keep kotlinx.serialization & BouncyCastle classes used reflectively
-keepattributes *Annotation*, InnerClasses
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.** { *; }
-keep class com.packablock.keyturn.core.** { *; }
-keep class com.packablock.keyturn.data.** { *; }
