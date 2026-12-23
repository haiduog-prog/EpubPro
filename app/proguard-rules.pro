# ProGuard / R8 rules for EpubPro

# Keep Kotlin annotations & reflection components
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# Jetpack Compose rules
-keep class androidx.compose.runtime.** { *; }
-keepclassmembers class * {
    @androidx.compose.runtime.Composable *;
}

# Kotlin Coroutines
-keepclassmembers class kotlinx.coroutines.** { *; }

# Hilt / Dagger
-keep class * extends dagger.hilt.internal.UnsafeCasts { *; }
-keepclassmembers class * {
    @dagger.hilt.** *;
}

# Android Architecture Components / ViewModel
-keep class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# Room Database (if used)
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# EPUB / Reader models & Data classes (Prevent obfuscation of serialized fields)
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Gson tao DTO bang reflection nen R8 full mode tuong lop khong bao gio duoc khoi tao va bien no thanh
# abstract hoac xoa han. Luc do lam moi token that bai am tham va server thu hoi phien dang nhap.
# Giu ca lop lan constructor rong (de gia tri mac dinh cua data class con tac dung).
-keepclasseswithmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-if class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers class <1> {
    <init>();
}
# Payload cache Book Bible doc bang Gson nhung khong dung @SerializedName.
-keep class com.epubpro.core.storage.bookbible.SnapshotMetadataPayload { *; }

# Gson TypeToken: R8 full mode xoa generic signature cua lop vo danh `object : TypeToken<...>() {}`,
# lam Gson nem IllegalStateException luc khoi tao (Gson 2.10 chua kem consumer rules).
-keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken
-keep,allowobfuscation,allowshrinking class * extends com.google.gson.reflect.TypeToken

# Keep data classes in domain if reflection/serialization is used
-keep class com.epubpro.domain.model.** { *; }

# WebView JavascriptInterface (ReaderJsBridge)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Sherpa ONNX TTS
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ONNX Runtime Java API (VietOCR): JNI tạo và gọi ngược các lớp này.
-keep class ai.onnxruntime.** { *; }

