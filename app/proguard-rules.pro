# Keep readable stack traces for release diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Application and Activity entry points
-keep class com.offlinecube.solver.SolverApp { *; }
-keep class com.offlinecube.solver.MainActivity { *; }
