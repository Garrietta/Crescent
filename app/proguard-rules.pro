# Shrink and optimise, but keep names: the source is public, and a crash report read on the
# phone has to make sense without a mapping file.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Names stored in people's settings and files.
-keepclassmembers enum com.garrietta.crescent.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
