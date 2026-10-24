# Consumer ProGuard rules for NoticeFlow SDK
# Keep all public API classes and AIDL-generated stubs
-keep public class com.spark.noticeflow.sdk.** { public *; }
-keep class com.spark.noticeflow.sdk.INoticeFlowSdk { *; }
-keep class com.spark.noticeflow.sdk.INoticeFlowSdk$* { *; }
-keepclassmembers class com.spark.noticeflow.sdk.INoticeFlowSdk$Stub { *; }
