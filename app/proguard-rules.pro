# Native method names are kept by the default rules, which is what ties lfg_jni.cpp to
# Hoshidicts, Vocr, ScreenAi and AnimatedWebp.

# Line numbers in a crash report from a handheld are worth more than the bytes.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Shizuku starts this by name, in a process of its own, from LFG's APK.
-keep class io.github.beesan.lfg.core.GrantService { <init>(); }
