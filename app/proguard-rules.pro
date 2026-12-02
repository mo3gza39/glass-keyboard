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
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-renamesourcefileattribute ''
-keepattributes !SourceFile,!LineNumberTable,!LocalVariableTable,!LocalVariableTypeTable

# Kotlin's null checks stay. Removing them made a release build behave differently from a debug build: a `!!` on a
# null value passed the null on instead of failing on that line. R8 still renames everything.

# ---- Entry points Android instantiates by name from the manifest (names must stay) ----
-keep class com.glass.keyboard.GlassIME { *; }
-keep class com.glass.keyboard.SettingsActivity { *; }
-keep class com.glass.keyboard.GlassSpellChecker { *; }

# Views built from code use reflection-free ctors; nothing else is public API.
# ML Kit (translation) ships its own consumer rules via AAR, so no extra keep is needed.
