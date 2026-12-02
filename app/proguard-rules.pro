# ============================================================================
#  Glass Keyboard — release hardening
#  Proprietary. Reverse engineering, decompilation and automated/AI analysis
#  of this build are not permitted. See NOTICE.
# ============================================================================

# ---- Maximum obfuscation ----
-allowaccessmodification
-repackageclasses ''
-flattenpackagehierarchy ''
-overloadaggressively
-optimizationpasses 5
-mergeinterfacesaggressively

# Scramble names using a short dictionary (harder to read in a decompiler)
-obfuscationdictionary proguard-dict.txt
-classobfuscationdictionary proguard-dict.txt
-packageobfuscationdictionary proguard-dict.txt

# Strip all logging and debug metadata
-assumenosideeffects class android.util.Log { *; }
-renamesourcefileattribute ''
-keepattributes !SourceFile,!LineNumberTable,!LocalVariableTable,!LocalVariableTypeTable

# Remove the Kotlin null-check calls that embed original parameter names as strings
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNullParameter(...);
    public static void checkNotNull(...);
    public static void checkNotNullExpressionValue(...);
    public static void checkParameterIsNotNull(...);
    public static void checkExpressionValueIsNotNull(...);
    public static void throwNpe(...);
    public static void throwUninitializedPropertyAccessException(...);
}

# ---- Entry points Android instantiates by name from the manifest (names must stay) ----
-keep class com.glass.keyboard.GlassIME { *; }
-keep class com.glass.keyboard.SettingsActivity { *; }
-keep class com.glass.keyboard.GlassSpellChecker { *; }

# Views built from code use reflection-free ctors; nothing else is public API.
# ML Kit (translation) ships its own consumer rules via AAR, so no extra keep is needed.
