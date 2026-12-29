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
-dontobfuscate
-keep,allowoptimization class is.xyz.mpv.** { public protected *; }
-keep,allowoptimization class net.mediaarea.mediainfo.lib.** { public protected *; }
# TDLib JNI bindings (Telegram source)
-keep class org.drinkless.tdlib.** { *; }
-keep class io.github.tdlibandroid.ktx.** { *; }
-dontwarn org.drinkless.tdlib.**
-dontwarn org.xmlpull.v1.**
-dontnote org.xmlpull.v1.**
-dontwarn org.slf4j.impl.StaticLoggerBinder

# SMBJ ProGuard Rules
# Keep SMBJ classes
-keep class com.hierynomus.smbj.** { *; }
-keep class com.hierynomus.mssmb2.** { *; }
-keep class com.hierynomus.msdtyp.** { *; }
-keep class com.hierynomus.msfscc.** { *; }
-keep class com.hierynomus.protocol.** { *; }
-keep class com.hierynomus.spnego.** { *; }
-keep class com.hierynomus.ntlm.** { *; }
-keep class com.hierynomus.security.** { *; }

# JGSS (Kerberos/SPNEGO) - Optional, not needed for basic NTLM auth
# These are used for domain authentication, which we don't use
-dontwarn org.ietf.jgss.**
-dontnote org.ietf.jgss.**

# MBassador (event bus used by SMBJ) - EL (Expression Language) is optional
-dontwarn net.engio.mbassy.dispatch.el.**
-dontnote net.engio.mbassy.dispatch.el.**
-dontwarn javax.el.**
-dontnote javax.el.**

# Keep MBassador core classes
-keep class net.engio.mbassy.** { *; }

# BouncyCastle (crypto provider used by SMBJ)
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# ASN.1 classes
-keep class com.hierynomus.asn1.** { *; }

# Keep all classes that use reflection or are loaded dynamically
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses
-keepattributes EnclosingMethod

# Keep serializable classes
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
# CS3 (test-cs3): .cs3 plugins link against the host runtime API by exact
# class/method name (PathClassLoader + reflection). R8 shrink/optimization
# stays ON for the rest of the app, but the plugin-facing surface must not
# be stripped or renamed, or provider loading/settings break at runtime.
# dontobfuscate is already set above. NO allowoptimization here: R8 would
# mark plugin-overridden methods final (no subclass inside the app), and
# every .cs3 then dies with LinkageError "overrides final method"
# (HDhub4uPlugin.load vs BasePlugin.load, build 48 dump log).
-keep class com.lagradost.** { *; }
# Plugin dex also links against the host Kotlin stdlib and every shared
# library by exact name/member. Build 49 kept NONE of kotlin/androidx/
# material/okhttp, so R8 stripped kotlin.Result.Companion (unused inside
# the app) and every plugin died at install with NoSuchFieldError
# "No field Companion ... in class Lkotlin/Result;" (HDhub4u, Hdmovie2,
# FourKHDHub dump log). Build 51 kept { *; } on everything and size went
# 61.4 -> 73.9 MB. Narrowed 2026-12-29: the big libraries (kotlin,
# kotlinx, okhttp, okio, androidx, material) keep every class plus
# public/protected members - that is the exact surface plugin bytecode
# can link against (Companion fields and $default methods are public;
# private members are unreachable from another dex). No allowoptimization,
# so kept methods are never marked final. The smaller plugin-facing
# libraries below (jackson/gson/jsoup/ktor/rhino/...) stay { *; } whole:
# reflection-heavy and small. lagradost stays { *; } whole above.
-keep class kotlin.** { public protected *; }
-keep interface kotlin.** { public protected *; }
-keep class kotlinx.** { public protected *; }
-keep interface kotlinx.** { public protected *; }
-keep class okhttp3.** { public protected *; }
-keep interface okhttp3.** { public protected *; }
-keep class okio.** { public protected *; }
-keep interface okio.** { public protected *; }
-keep class androidx.** { public protected *; }
-keep interface androidx.** { public protected *; }
-keep class com.google.android.material.** { public protected *; }
-keep interface com.google.android.material.** { public protected *; }
-keep class org.jetbrains.annotations.** { public protected *; }
-keep class com.fasterxml.jackson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.fleeksoft.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.conscrypt.** { *; }
-keep class dev.whyoleg.** { *; }
-keep interface dev.whyoleg.** { *; }
-keep class com.uwetrottmann.** { *; }
-keep class io.ktor.** { *; }
-keep interface io.ktor.** { *; }
-keep class org.schabi.newpipe.** { *; }
-keep class com.google.gson.** { *; }
-keep class retrofit2.** { *; }
-keep interface retrofit2.** { *; }
-keep class me.xdrop.** { *; }
-dontwarn io.ktor.**
-dontwarn org.schabi.newpipe.**
-dontwarn dev.whyoleg.cryptography.**
-dontwarn com.lagradost.**
-dontwarn org.mozilla.javascript.**
# jsoup's optional RE2/J regex backend is not bundled; jsoup falls back to
# java.util.regex when it is absent. Without this R8 fails the release build
# on the missing com.google.re2j.Matcher reference.
-dontwarn com.google.re2j.**
# Jackson/Rhino/Conscrypt reference desktop-JDK and annotation classes that
# do not exist on Android and are only touched behind runtime checks.
# R8 reports them one build at a time; dontwarn the known optional set.
-dontwarn java.beans.**
-dontwarn javax.annotation.**
-dontwarn javax.naming.**
-dontwarn sun.misc.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn com.google.errorprone.**
-dontwarn org.checkerframework.**
