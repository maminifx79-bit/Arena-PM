# Retrofit reads annotations and suspend signatures at runtime.
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault
-keep interface ir.avayekar.CloudApi { *; }
-keep class ir.avayekar.VoiceWorker { public <init>(...); }
