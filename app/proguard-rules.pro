# Room membuat StoreDatabase_Impl dan DAO lewat refleksi.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class id.ajtelektronik.pos.** { *; }
-dontwarn androidx.room.paging.**

# Compose dan Kotlin metadata
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations
-keep class kotlin.Metadata { *; }
-keepclassmembers class **$WhenMappings { <fields>; }
-dontwarn kotlinx.coroutines.debug.**
