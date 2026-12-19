# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# R8 optimization/obfuscation and safe reflection metadata.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Room entities and Kotlin serialization payload models are accessed by generated
# adapters, database mappers and sync payload conversion.
-keep @kotlinx.serialization.Serializable class com.example.data.model.** { *; }
-keep class com.example.data.model.** { *; }

# Preserve generated serializers/adapters where they are discovered by convention.
-keep class **$$serializer { *; }
-keep class **JsonAdapter { *; }

# Retain source-level names only for crash stack line mapping; application logic
# and UI classes remain eligible for R8 obfuscation.
