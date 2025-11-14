############################################
# Quincy (Android) - ProGuard / R8 rules
############################################

# Preserve useful debug info in crash reports
-keepattributes SourceFile,LineNumberTable,LocalVariableTable,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,RuntimeVisibleParameterAnnotations

# -------------------------------------------------
# TensorFlow Lite (interpreter, support, delegates)
# -------------------------------------------------
-keep class org.tensorflow.lite.** { *; }
-keep class org.tensorflow.lite.support.** { *; }
-keep class org.tensorflow.lite.gpu.** { *; }
-keep class org.tensorflow.lite.nnapi.** { *; }
# If you export or use Select TF Ops, keep Flex ops (harmless if unused)
-keep class org.tensorflow.lite.flex.** { *; }
# If you ever use TFLite Task APIs (vision/audio/text), keep them too
-keep class org.tensorflow.lite.task.** { *; }
# Suppress TFLite warnings
-dontwarn org.tensorflow.**

# ---------------------------------------------
# Google ML Kit
# ---------------------------------------------
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
# ML Kit sometimes references internal GMS packages; suppress their warnings
-dontwarn com.google.android.gms.internal.mlkit_vision_common.**
-dontwarn com.google.android.gms.internal.mlkit_vision_text.**
-dontwarn com.google.android.gms.internal.mlkit_vision_barcode.**

# ---------------------------------------------
# Google Drive / Google API Client & HTTP stack
# ---------------------------------------------
-keep class com.google.api.client.** { *; }
-keep class com.google.api.services.** { *; }
-keep class com.google.api.services.drive.** { *; }
-keep class com.google.api.** { *; }
-keep class com.google.apis.** { *; }
-keep class com.google.http.client.** { *; }
-dontwarn com.google.api.client.**
-dontwarn com.google.http.client.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn javax.inject.**
-dontwarn jsr305.**

# If using Gson reflection with Google API models, keep their model classes
-keep class com.google.api.services.**.model.** { *; }
-keepclassmembers enum * { *; }

# ---------------------------------------------
# Gson
# ---------------------------------------------
-keep class com.google.gson.** { *; }
-keepattributes *Annotation*
-dontwarn com.google.gson.**

# ---------------------------------------------
# WorkManager (if workers referenced by name/reflectively)
# ---------------------------------------------
-keep class ** extends androidx.work.ListenableWorker { *; }

# ---------------------------------------------
# OkHttp / Okio (silence harmless warnings)
# ---------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**

# ---------------------------------------------
# ExoPlayer / (optional) Media3
# ---------------------------------------------
-keep class com.google.android.exoplayer2.** { *; }
-dontwarn com.google.android.exoplayer2.**
# If you switch to Media3 later:
# -keep class androidx.media3.** { *; }
# -dontwarn androidx.media3.**

# ---------------------------------------------
# General notes
# ---------------------------------------------
# CameraX, Lifecycle, ConstraintLayout, ExifInterface typically need no rules.
# Add app-specific keeps here if you use reflection or Gson on your own classes, e.g.:
# -keep class com.example.quincyedgepaced.model.** { *; }
# -keepclassmembers class com.example.quincyedgepaced.model.** { *; }
