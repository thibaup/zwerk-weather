# Vendor OEM blur reflection probes gracefully fall back when absent.
-dontwarn com.oplus.**

# Preserve stack frames/line numbers usefully without blocking optimization.
-keepattributes SourceFile,LineNumberTable
