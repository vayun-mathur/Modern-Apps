# Module-specific R8/ProGuard rules for :appstore.

# apksig ASN.1 BER decoder and DER encoder (used by ApkCertificates.verifySplitFallback
# and SourceStampVerifier) reflectively inspect @Asn1Class/@Asn1Field annotations,
# instantiate container classes via Class.getConstructor().newInstance(), read/write
# @Asn1Field fields, and resolve List<T> element types from generic field signatures
# via Field.getGenericType().getTypeName() -> Class.forName().
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature
-keep @interface com.android.apksig.internal.asn1.Asn1Class { *; }
-keep @interface com.android.apksig.internal.asn1.Asn1Field { *; }
-keep enum com.android.apksig.internal.asn1.Asn1Type { *; }
-keep enum com.android.apksig.internal.asn1.Asn1TagClass { *; }
-keep enum com.android.apksig.internal.asn1.Asn1Tagging { *; }
-keep class com.android.apksig.internal.asn1.Asn1OpaqueObject { *; }
-keep @com.android.apksig.internal.asn1.Asn1Class class * {
    public <init>();
    @com.android.apksig.internal.asn1.Asn1Field <fields>;
}
