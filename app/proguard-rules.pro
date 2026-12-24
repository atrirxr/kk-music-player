-keep class com.ran.kk_music_player.data.model.Song { *; }
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
