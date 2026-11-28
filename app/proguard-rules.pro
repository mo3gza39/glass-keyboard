# ---- Maximum obfuscation ----
-allowaccessmodification
-repackageclasses ''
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

# ---- Entry points Android instantiates by name (must be kept) ----
-keep class com.glass.keyboard.GlassIME { *; }
-keep class com.glass.keyboard.SettingsActivity { *; }

# Views built from code use reflection-free ctors; nothing else is public API.
# ML Kit (translation) ships its own consumer rules via AAR, so no extra keep is needed.
