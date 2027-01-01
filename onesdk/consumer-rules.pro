# OneSDK — 이 규칙은 SDK 를 쓰는 앱의 R8/ProGuard 에 자동으로 함께 적용된다.

# 매니페스트에 선언된 FCM 서비스(앱이 상속할 수 있다)
-keep class im.onecloud.onesdk.OneSDKMessagingService { *; }

# 웹뷰 · HTML 인앱 브리지 — JS 에서 이름으로 부르므로 메서드 이름을 지킨다
-keepattributes JavascriptInterface
-keepclassmembers class im.onecloud.onesdk.** {
    @android.webkit.JavascriptInterface <methods>;
}
