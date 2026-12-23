# ML Kit creates its component registrars by reflection. Since AGP 9, keeping a class no longer keeps its
# no-argument constructor, so without this every scanner crashes in release builds.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# Optional JPEG 2000 decoder that PDFBox looks for; those pictures are left as they are.
-dontwarn com.gemalto.jp2.**
