# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class io.syncserve.app.**$$serializer { *; }
-keepclassmembers class io.syncserve.app.** { *** Companion; }
-keepclasseswithmembers class io.syncserve.app.** { kotlinx.serialization.KSerializer serializer(...); }

# --- Embedded Git server -----------------------------------------------------
# JGit is reflection-light but ships optional paths (FS discovery, SSH
# factories, ServiceLoader lookups) that R8 cannot see; keep the library
# intact and silence its optional logging backend.
-keep class org.eclipse.jgit.** { *; }
-keep class org.slf4j.** { *; }
-dontwarn org.slf4j.impl.**
-dontwarn javax.servlet.**
-dontwarn org.osgi.**
-keep class fi.iki.elonen.** { *; }
