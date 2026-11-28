-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Reflectively loaded generated locale classes and Rhino JS engine required by NewPipeExtractor.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.tools.**
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**

# QuickJS ships narrow consumer keep rules (QuickJs, QuickJsException, binding.*); suppress missing desktop warnings.
-dontwarn com.dokar.quickjs.**
-dontwarn org.chromium.net.**
-dontwarn com.google.android.gms.net.**
-keep class org.chromium.net.httpflags.** { *; }
