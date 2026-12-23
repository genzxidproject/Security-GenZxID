# Experimental "lean" variant: tree shaking only.
-dontobfuscate
-dontoptimize

# Terminal emulator: the engine implements TerminalSessionClient through java.lang.reflect.Proxy
# and the native libraries call back into these classes by name.
-keep class com.termux.terminal.** { *; }
-keep interface com.termux.terminal.TerminalSessionClient { *; }
-keep class com.example.data.ssh.PhonePty { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# Entry points resolved by the system from the manifest, and enums stored by name.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }
