# JNI entry points for the llama.cpp / whisper.cpp engines (native libs are looked up by name).
-keepclasseswithmembernames class app.bitcall.ai.LlamaBridge { native <methods>; }
-keepclasseswithmembernames class app.bitcall.ai.WhisperBridge { native <methods>; }
# Started by name from Shizuku, outside the app.
-keep class app.bitcall.ears.EarsService { *; }
-keep class app.bitcall.ears.IEars { *; }
-keep class app.bitcall.ears.IEars$* { *; }
