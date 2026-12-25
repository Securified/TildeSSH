# JSch creates its algorithm, key and auth classes by name, with the no-arg constructor.
-keep class com.jcraft.jsch.** { <init>(); }

# Tilde's replacements for some of them (LimitedKdf.kt, LimitedSignatures.kt).
-keep class io.github.tildessh.core.ssh.Limited* { <init>(); }

# Optional JSch integrations that Tilde doesn't ship.
-dontwarn org.apache.logging.log4j.**
-dontwarn org.slf4j.**
-dontwarn com.sun.jna.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**

# R8 9.5.x sometimes narrows the Continuation parameter of these two, which makes builds
# differ. Keep the signatures until R8 is fixed.
-keepclassmembers,allowshrinking,allowobfuscation class kotlinx.coroutines.flow.FlowKt__LimitKt {
    private static java.lang.Object emitAbort$FlowKt__LimitKt(kotlinx.coroutines.flow.FlowCollector, java.lang.Object, java.lang.Object, kotlin.coroutines.Continuation);
    public static java.lang.Object access$emitAbort$FlowKt__LimitKt(kotlinx.coroutines.flow.FlowCollector, java.lang.Object, java.lang.Object, kotlin.coroutines.Continuation);
}

# Line numbers in stack traces, without the original file names.
-keepattributes LineNumberTable
-renamesourcefileattribute SourceFile
