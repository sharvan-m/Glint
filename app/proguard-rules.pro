# ML Kit creates these by name when the app starts. Its own rule keeps the classes but not their constructors,
# which newer build tools then remove. Without them no face or object is found and guided photos lose their finish.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
