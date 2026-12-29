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
# Narrowed again 2026-12-29 (size step, KING order): kotlinx/androidx keep
# only the subpackages a plugin can plausibly link. Runtime AAR bytecode
# scan: kotlinx serialization/coroutines/datetime/atomicfu only, androidx
# annotation only. Sample .cs3 plugin dex scan: kotlin, coroutines,
# serialization, jackson, okhttp - no androidx at all. Plugin settings UI
# is the androidx surface (compose/material3, activity/fragment/lifecycle,
# appcompat, preference, material views), so those stay public/protected.
# Everything else androidx (media3, room, navigation, datastore, work,
# paging, camera, ...) is app-internal: R8 may strip its unused classes,
# used ones stay reachable from app code. Same for other kotlinx.
-keep class kotlinx.coroutines.** { public protected *; }
-keep interface kotlinx.coroutines.** { public protected *; }
-keep class kotlinx.serialization.** { public protected *; }
-keep interface kotlinx.serialization.** { public protected *; }
-keep class kotlinx.datetime.** { public protected *; }
-keep interface kotlinx.datetime.** { public protected *; }
-keep class kotlinx.atomicfu.** { public protected *; }
-keep class kotlinx.io.** { public protected *; }
-keep interface kotlinx.io.** { public protected *; }
-keep class okhttp3.** { public protected *; }
-keep interface okhttp3.** { public protected *; }
-keep class okio.** { public protected *; }
-keep interface okio.** { public protected *; }
-keep class androidx.compose.** { public protected *; }
-keep interface androidx.compose.** { public protected *; }
-keep class androidx.activity.** { public protected *; }
-keep interface androidx.activity.** { public protected *; }
-keep class androidx.fragment.** { public protected *; }
-keep interface androidx.fragment.** { public protected *; }
-keep class androidx.lifecycle.** { public protected *; }
-keep interface androidx.lifecycle.** { public protected *; }
-keep class androidx.core.** { public protected *; }
-keep interface androidx.core.** { public protected *; }
-keep class androidx.appcompat.** { public protected *; }
-keep interface androidx.appcompat.** { public protected *; }
-keep class androidx.preference.** { public protected *; }
-keep interface androidx.preference.** { public protected *; }
-keep class androidx.annotation.** { public protected *; }
-keep interface androidx.annotation.** { public protected *; }
-keep class androidx.savedstate.** { public protected *; }
-keep interface androidx.savedstate.** { public protected *; }
-keep class androidx.recyclerview.** { public protected *; }
-keep interface androidx.recyclerview.** { public protected *; }
-keep class androidx.viewpager2.** { public protected *; }
-keep class androidx.transition.** { public protected *; }
-keep class androidx.customview.** { public protected *; }
-keep class androidx.drawerlayout.** { public protected *; }
-keep class androidx.coordinatorlayout.** { public protected *; }
-keep class androidx.constraintlayout.** { public protected *; }
-keep class androidx.webkit.** { public protected *; }
-keep class com.google.android.material.** { public protected *; }
-keep interface com.google.android.material.** { public protected *; }
-keep class org.jetbrains.annotations.** { public protected *; }
# Small plugin-facing libraries narrowed { *; } -> public/protected in
# the same step: private members are unreachable from plugin dex, and
# private members used internally stay reachable from the kept public
# roots. Rhino and Conscrypt stay { *; } whole (reflection/JNI).
-keep class com.fasterxml.jackson.** { public protected *; }
-keep class org.jsoup.** { public protected *; }
-keep class com.fleeksoft.** { public protected *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.conscrypt.** { *; }
-keep class dev.whyoleg.** { public protected *; }
-keep interface dev.whyoleg.** { public protected *; }
-keep class com.uwetrottmann.** { public protected *; }
-keep class io.ktor.** { public protected *; }
-keep interface io.ktor.** { public protected *; }
-keep class org.schabi.newpipe.** { public protected *; }
-keep class com.google.gson.** { public protected *; }
-keep class retrofit2.** { public protected *; }
-keep interface retrofit2.** { public protected *; }
-keep class me.xdrop.** { public protected *; }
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
