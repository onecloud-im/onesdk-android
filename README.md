# OneSDK for Android

한국어 · [English](README.en.md)

OneMessage 의 Android SDK 입니다. 앱 푸시(FCM) · 인앱 메시지 · 이벤트 수집을 한 번에 연결합니다. OneCloud 채팅 클라이언트도 들어 있습니다([11. 채팅](#11-채팅)).

- 패키지: `im.onecloud.onesdk` · Maven 좌표 `im.onecloud:onesdk-android:1.1.0`
- minSdk 21 · compileSdk 36 · Kotlin / Java 모두 지원(공개 API 는 `@JvmStatic`)
- 앱의 Kotlin 1.9 이상이면 됩니다(메타데이터 · 표준 라이브러리를 1.9 기준으로 만듦 — React Native 등 오래된 툴체인 대비)
- 의존성: `firebase-messaging` · `androidx.core` · `androidx.lifecycle-process` · `okhttp` 4.12(채팅의 WebSocket) (Compose 불필요)

## 1. 설치

### Gradle

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        mavenLocal() // Maven Central 공개 전에는 로컬 저장소에서
    }
}

// app/build.gradle.kts
dependencies {
    implementation("im.onecloud:onesdk-android:1.1.0")
}
```

Maven Central 공개 전에는 이 폴더에서 로컬 저장소(`~/.m2`)에 올려 씁니다.

```bash
cd onesdk-android
./gradlew :onesdk:publishToMavenLocal      # Windows: .\gradlew.bat :onesdk:publishToMavenLocal
```

### Firebase(FCM) 설정

푸시는 FCM 으로 받습니다. SDK 는 `firebase-messaging` 을 포함하지만 **Firebase 프로젝트 설정은 앱이 합니다.**

1. Firebase 콘솔에서 Android 앱을 등록하고 `google-services.json` 을 `app/` 에 넣습니다.
2. google-services 플러그인을 적용합니다.

```kotlin
// 루트 build.gradle.kts
plugins { id("com.google.gms.google-services") version "4.4.2" apply false }
// app/build.gradle.kts
plugins { id("com.google.gms.google-services") }
```

3. 콘솔 **메시지 → 설정 → 채널 → Android 앱 푸시 (Firebase)** 에 Firebase 서비스 계정 JSON 을 올립니다.

Firebase 설정이 없으면 SDK 는 경고 로그만 남기고 푸시 없이 이벤트 · 인앱만 동작합니다.

## 2. 시작(3줄)

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        OneSDK.init(this, "omk_pub_…") // 콘솔 > 연동의 클라이언트 키
    }
}
```

- 서버 키(`omk_srv_…`)는 앱에 넣지 마세요. 넣으면 SDK 가 시작하지 않습니다.
- `init()` 전에 부른 메서드는 쌓였다가 `init()` 뒤에 실행됩니다. 모든 메서드는 아무 스레드에서나 불러도 안전하고, 핸들러는 메인 스레드에서 불립니다.

설정을 바꾸려면:

```kotlin
OneSDK.init(
    this, "omk_pub_…",
    OneSDKConfig.builder()
        .flushIntervalMs(10_000)      // 전송 주기(1~60초)
        .maxBatchSize(50)             // 한 번에 보낼 항목 수(1~100)
        .maxQueueSize(1_000)          // 기기에 쌓아 둘 최대 항목 수
        .sessionTimeoutMs(30 * 60_000)
        .autoTrack(true)              // 세션 · 화면 · 알림 · 첫 실행 자동 수집
        .inAppEnabled(true)
        .requestPushOnInit(false)     // true 면 첫 화면에서 알림 권한을 묻는다(Android 13+)
        .logLevel(LogLevel.DEBUG)
        .build(),
)
```

Java:

```java
OneSDK.init(this, "omk_pub_…", OneSDKConfig.builder().logLevel(LogLevel.DEBUG).build());
```

## 3. 사용자 · 이벤트

> `setUserId` 만으로는 기기가 회원과 연결되지 않습니다. 로그인한 뒤 `OneSDK.getDeviceId()` 값을 내 서버로 보내고, 서버가 로그인을 확인해 서버 키로 `POST /v1/device-identity` 를 불러야 회원 ID 로 메시지를 보낼 수 있습니다. 로그아웃하면 서버에서 `userId` 를 `null` 로 보냅니다. [사용자 식별 안내](https://docs.onecloud.im/message/sdk/#사용자-식별)

```kotlin
OneSDK.setUserId("user_123")                 // 로그인
OneSDK.setUserId(null)                       // 로그아웃(또는 OneSDK.reset())
OneSDK.setProfile(Profile(email = "a@b.com", phone = "01012345678", name = "홍길동"))

OneSDK.setTags(mapOf("grade" to "VIP"))
OneSDK.updateTags(
    TagOperations.builder()
        .increment("visit_count")
        .append("interests", "shoes")
        .setOnce("first_source", "naver")
        .unset("coupon")
        .build(),
)

OneSDK.track("cart_viewed", mapOf("total" to 39000))
OneSDK.setConsent(ConsentChannel.SMS, true)  // 마케팅 수신 동의
```

커머스 표준 이벤트:

```kotlin
val knit = Product("sku_1", name = "니트", price = 39000.0, quantity = 1, currency = "KRW")
OneSDK.trackProductViewed(knit)                                   // product_viewed
OneSDK.trackCartItemAdded(knit)                                   // cart_item_added
OneSDK.trackCheckoutStarted(Order("o_1", 39000.0, "KRW", listOf(knit)))   // checkout_started
OneSDK.trackOrderCompleted(Order("o_1", 39000.0, "KRW", listOf(knit)))    // order_completed
```

이벤트 이름은 영문 · 숫자 · `_` `-` `.` (128자)이고, `$` 로 시작하는 이름은 SDK 예약입니다.
자동 수집: `$first_open` · `$session_start` · `$session_end` · `$screen`(Activity 이름) · `$push_opened`.

Activity 하나에 화면이 여럿이면(Compose · Fragment) 화면 이름을 직접 보내세요.

```kotlin
OneSDK.trackScreen("ProductDetail", mapOf("productId" to "sku_1"))
```

## 4. 푸시

추가 설정 없이 동작합니다. SDK 매니페스트의 `OneSDKMessagingService` 가 토큰을 등록하고 OneMessage 알림을 띄웁니다.

```kotlin
// 알림 권한(Android 13+). 12 이하는 권한이 필요 없어 현재 상태를 돌려준다
OneSDK.requestPushPermission(activity) { granted -> }
OneSDK.isPushEnabled()
OneSDK.setPushSubscribed(false)  // 앱 안 "알림 받기" 끄기

// 알림을 눌렀을 때(앱이 꺼져 있다 켜진 경우도 등록하는 순간 전달)
OneSDK.onNotificationOpened { n -> n.url; n.actionId; n.data }

// 앱이 앞에 있을 때 받은 알림 — display() 를 불러야 표시된다
OneSDK.onNotificationReceived { event ->
    if (!isChatScreen) event.display()
}
```

- 알림 채널: 기본 `onesdk_default`(없으면 만듦). 메시지에 채널 ID 가 있으면 그 채널을 씁니다(앱이 미리 만들어 두세요).
- 아이콘 · 색: 매니페스트 `<application>` 안에

```xml
<meta-data android:name="im.onecloud.onesdk.notification_icon" android:resource="@drawable/ic_stat_notify" />
<meta-data android:name="im.onecloud.onesdk.notification_color" android:resource="@color/brand" />
```

### 앱에 이미 FirebaseMessagingService 가 있다면

같은 동작(MESSAGING_EVENT)의 서비스는 하나만 불립니다. 앱 서비스(우선순위 0)가 SDK 서비스(-100)보다 먼저이므로, 앱 서비스에서 SDK 로 넘겨 주세요.

```kotlin
class MyMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        OneSDK.setPushToken(token)
        // 앱의 기존 처리
    }
    override fun onMessageReceived(message: RemoteMessage) {
        if (OneSDK.handleRemoteMessage(this, message)) return // OneMessage 알림이면 SDK 가 처리
        // 앱의 다른 푸시 처리
    }
}
```

또는 `OneSDKMessagingService` 를 상속해 `onUnhandledMessage` · `onNewPushToken` 을 덮어쓰고 앱 매니페스트에 선언해도 됩니다.

## 5. 인앱 메시지

앱이 앞으로 올 때 · 이벤트 뒤 · 화면 이동 때 자동으로 조회해 현재 Activity 위에 띄웁니다(모달 · 바텀 시트 · 전체 화면 · 상단/하단 배너 · HTML).

```kotlin
OneSDK.showInApp("promo_tab")   // 직접 조회(같은 트리거는 2초에 한 번)
OneSDK.pauseInApp()             // 결제 화면 등에서 막기
OneSDK.resumeInApp()
OneSDK.onInAppAction { action -> // 버튼 동작이 custom 일 때
    if (action.name == "open_coupon") openCoupon(action.data)
}
```

HTML 인앱 안에서는 `window.OneSDKInApp` 을 쓸 수 있습니다:
`track(name, props)` · `setTags(tags)` · `openUrl(url)` · `close(days?)` · `requestPush()` · `action(name, data)`.

## 6. 웹뷰 연동

앱 안 웹페이지에서 같은 사용자로 이벤트를 보내려면 페이지를 불러오기 전에 붙입니다(신뢰하는 내 페이지에만).

```kotlin
OneSDK.attachWebView(webView)
webView.loadUrl("https://shop.example.com")
```

웹페이지에 OneSDK 웹 SDK 가 있으면 브리지를 스스로 찾아 사용자 · 이벤트 · 태그 · 프로필 · 동의 · 푸시 호출을 앱으로 넘깁니다
(따로 할 일 없음). 직접 부를 때는:

```js
// 웹페이지
if (window.OneSDKBridge) {
  // 통합 호출 — 웹 SDK · iOS 와 같은 모양. args 는 순서 배열 또는 이름 객체
  OneSDKBridge.postMessage(JSON.stringify({ method: "track", args: ["cart_viewed", { total: 39000 }] }));
  OneSDKBridge.postMessage(JSON.stringify({ method: "track", args: { name: "cart_viewed", props: { total: 39000 } } }));

  // 개별 호출 — 객체 · 배열은 JSON 문자열로
  OneSDKBridge.setUserId("user_123");
  OneSDKBridge.track("cart_viewed", JSON.stringify({ total: 39000 }));
  OneSDKBridge.trackScreen("Cart", null);
  OneSDKBridge.setTags(JSON.stringify({ grade: "VIP" }));
  OneSDKBridge.updateTags(JSON.stringify([{ op: "increment", key: "visit_count", value: 1 }]));
  OneSDKBridge.removeTags(JSON.stringify(["coupon"]));
  OneSDKBridge.setProfile(JSON.stringify({ email: "a@b.com" }));
  OneSDKBridge.setConsent("push", true);
  OneSDKBridge.setPushSubscribed(true);
  OneSDKBridge.requestPushPermission();
  OneSDKBridge.showInApp("promo");
  OneSDKBridge.getDeviceId(); OneSDKBridge.getUserId(); OneSDKBridge.getInfo();
}
```

통합 호출 메서드: `setUserId [userId]` · `track [name, props]` · `trackScreen [name, props]` · `setTags [tags]` ·
`updateTags [ops]` · `removeTags [keys]` · `setProfile [profile]` · `setConsent [channel, granted]` ·
`setPushSubscribed [subscribed]` · `requestPushPermission []` · `showInApp [trigger]`.

## 7. 개인정보

```kotlin
OneSDK.optOut(true)   // 수집 · 전송 중지, 쌓인 항목 삭제(다음 실행에도 유지)
OneSDK.optOut(false)
OneSDK.reset()        // 로그아웃: 사용자 ID 지움(기기 ID 유지)
OneSDK.getDeviceId()  // 앱을 지우기 전까지 유지되는 기기 ID
```

## 8. 동작 방식

- 이벤트는 기기 파일 큐(최대 1,000개, 앱을 다시 켜도 유지)에 쌓였다가 주기(기본 10초) · 개수(기본 50개) · 앱이 뒤로 갈 때 묶어서 보냅니다.
- 네트워크 오류 · 5xx 는 지수 백오프(1초부터 최대 5분, ±20%)로 다시 보내고, 429 는 `Retry-After` 를 따릅니다. 그 밖의 4xx 는 그 묶음을 버리고 오류 로그를 남깁니다.
- 시작할 때 `/v1/sdk/init` 으로 기기를 등록하고 서버 설정(전송 주기 · 인앱 켜짐 등)을 받아 적용합니다.
- 세션은 30분 동안 활동이 없으면 끝납니다.

## 9. ProGuard / R8

SDK 에 소비자 규칙(`consumer-rules.pro`)이 들어 있어 따로 넣을 것은 없습니다.
(메시지 수신 서비스와 웹뷰 `@JavascriptInterface` 메서드를 지킵니다.)

## 10. 문제 해결

| 증상 | 확인할 것 |
| --- | --- |
| 로그에 "Firebase 가 초기화되지 않아…" | `google-services.json` · google-services 플러그인 적용 |
| 알림이 안 옴 | 알림 권한(Android 13+) · `isPushEnabled()` · 콘솔의 FCM 서비스 계정 · 앱 서비스가 `handleRemoteMessage` 를 부르는지 |
| "초기화가 거부됐습니다(HTTP 401)" | 클라이언트 키(`omk_pub_…`) · 키에 허용된 패키지 이름 |
| 이벤트가 콘솔에 늦게 보임 | 전송 주기(기본 10초) — `OneSDK.flush()` 로 바로 보내기 |
| 인앱이 안 뜸 | `inAppEnabled` · `pauseInApp()` 상태 · "다시 보지 않기" 기간 · 캠페인 대상 조건 |
| 로그 보기 | `OneSDK.setLogLevel(LogLevel.DEBUG)` 후 Logcat 태그 `OneSDK` |

## 11. 채팅

OneCloud 채팅에 붙는 클라이언트입니다. 화면은 앱이 그리거나 [화면 키트](#13-채팅--피드-화면-키트)를 씁니다. `OneSDK.init` 과 따로 씁니다.

```kotlin
import im.onecloud.onesdk.chat.*

// 고객 서버가 만든 사용자 토큰, 또는 서버 키로 서명한 JWT 를 돌려줍니다.
// 백그라운드 스레드에서 부르며, 끝나기 전에 SDK 가 다시 부릅니다
val chat = ChatClient(context, "kim", { userId -> api.fetchChatToken(userId) })

chat.addListener(object : ChatClientListener() {
    override fun onChannelsChanged(channels: List<ChatChannel>) = showChannels(channels) // 고정한 채널 먼저, 그다음 최근 글 순서
    override fun onUnreadChanged(unread: ChatUnread) = showBadge(unread.messages)
})
chat.connect { me, error -> if (error != null) showError(error) }

chat.direct("lee") { channel, _ ->
    channel ?: return@direct
    channel.addListener(object : ChatChannelListener() {
        override fun onMessagesChanged(channel: ChatChannel, messages: List<ChatMessage>) = showMessages(messages)
    })
    channel.open()
    channel.send("안녕하세요")
    channel.markRead()
}

// 화면을 나갈 때 channel.close(), 로그아웃할 때 chat.disconnect()
```

- 음성 · 영상은 들어 있지 않습니다. 걸려 온 전화(`onCall`)와 채널의 통화 상태(`channel.info.call`)만 알려 줍니다.
- 채팅 서버 키(`ocs_…`)는 앱에 넣지 마세요. 앱에는 사용자 토큰만 줍니다.
- 메서드는 어느 스레드에서 불러도 되고, 콜백과 리스너는 메인 스레드에서 옵니다. `channel.messages` 같은 목록은 바뀔 때마다 새로 만들므로 그대로 `StateFlow` 나 어댑터에 넘겨도 됩니다.
- `send()` 한 글은 바로 `channel.messages` 끝에 보입니다. 실패하면 `local.state` 가 `FAILED` 로 남으니 `channel.retry(m)` 나 `channel.discard(m)` 를 부르세요. 다시 보내도 두 번 저장되지 않습니다.
- 이전 글은 `channel.loadOlder()`, 더 있는지는 `channel.hasMore` 입니다.
- 파일은 `channel.upload(ChatUpload.fromUri(context, uri)) { file, _ -> … }` 로 올린 뒤 `send("", ChatSendOptions(files = listOf(file)))` 로 보냅니다. 볼 주소는 `channel.fileUrl(file)` 이고, 잠시 동안만 열리므로 열 때마다 부르세요.
- 올리기 전에 `fileProblem(upload.name, upload.type, upload.size, chat.me!!.fileLimits)` 로 보낼 수 있는 파일인지 봅니다. `null` 이면 보낼 수 있고, 아니면 까닭(`TOO_LARGE` · `EXTENSION` · `TYPE`)입니다. 콘솔에서 정한 크기 · 형식 · 확장자를 서버와 같은 규칙으로 보고, 서버도 올릴 때 다시 확인합니다. 채널에서 `LIMITS_BYPASS` 권한이 있는 사람은 크기만 봅니다(`ChatFileLimits(chat.me!!.fileMaxMb)`).
- 투표는 `channel.send("", ChatSendOptions(poll = ChatPollInput("어디로 갈까요?", listOf("바다", "산"))))` 로 만듭니다. 결과는 `message.poll`, 내가 고른 보기의 번호는 `message.voted` 입니다. `channel.vote(seq, listOf(0))` 은 보낸 목록이 내 선택의 전부이고 빈 목록이면 취소합니다. `channel.closePoll(seq)` 로 끝내면 다시 열 수 없습니다.
- `channel.forward(listOf(seq), otherChannelId)` 는 글을 한 번에 10개까지 다른 채널로 전달합니다. 받은 쪽의 글은 `message.forwarded` 가 `true` 입니다.
- 링크 미리 보기(`message.preview`)는 콘솔에서 켠 앱에서만 옵니다. 음성 메시지는 `durationMs`(밀리초)와 `waveform`(0–100, 100개까지)이 있는 오디오 파일입니다.
- 내 목록에서 채널을 고정(`channel.star()`) · 보관(`channel.archive()`)할 수 있습니다. 보관한 채널은 `chat.channels` 에서 빠지고 `chat.archivedChannels { page, _ -> }` 에 있습니다. 새 글이 오면 목록으로 돌아오지만, 알림을 끈 채널은 그대로입니다.
- `chat.search("제주") { result, _ -> }` 는 내 대화 전체에서 글을 찾습니다(두 글자부터). 채널마다 최근 글 몇 개가 오고, 다음은 `result.nextCursor` 로 받습니다. `result.partial` 이면 글이 아주 많아 다 보지 못한 채널이 있습니다.
- 오류는 `ChatException`(`status` · `code` · `retryAfterSec`)이고, `status` 가 0 이면 네트워크 오류입니다.

끊기면 스스로 다시 붙습니다. 앱이 앞으로 나오거나 네트워크가 돌아오면 기다리지 않고 바로 붙으며, 이를 위해 SDK 매니페스트가 `ACCESS_NETWORK_STATE` 권한(사용자에게 묻지 않는 권한)을 넣습니다.

## 12. 활동 피드

글 · 댓글 · 반응 · 저장 · 팔로우 · 내 소식입니다. 채팅과 같은 의존성(`im.onecloud:onesdk-android`)에 들어 있고, `ChatClient` 의 `feeds` 로 씁니다. 콘솔에서 피드를 켠 앱에서만 됩니다(`chat.me?.feeds?.enabled`).

```kotlin
val list = chat.feeds.timeline()                 // 둘러보기 explore(), 피드 하나 posts("group:hiking")
list.addListener(object : ChatPostListListener() {
    override fun onChanged(list: ChatPostList) = showPosts(list.items, list.fresh) // fresh = "새 글 n개"
})
list.load()                                      // 더 받기 loadMore(), 새 글 보기 refresh(), 화면을 나갈 때 close()

chat.feeds.post(ChatCreatePost("오늘의 원두", tags = listOf("커피"))) { post, error -> }
chat.feeds.react(post, "❤️")                     // 바로 보이고, 거절되면 되돌립니다. bookmark() 도 같습니다
chat.feeds.comment(post.id, ChatCreateComment("맛있겠어요"))
chat.feeds.follow("user:lee") { status, _ -> }   // 받아 주어야 하는 피드면 PENDING

chat.feeds.addListener(object : ChatFeedsListener() {
    override fun onUnreadNoticesChanged(unread: Int) = showBell(unread)
})
```

- `posts(feedId)` 는 새 글 · 고침 · 지움 · 댓글을 실시간으로 받습니다. 타임라인은 새 글이 와도 목록이 움직이지 않고 `fresh` 만 오릅니다.
- 콘솔에서 비슷한 글을 묶게 한 피드는 `items` 대신 `groups` 에 들어옵니다. 묶지 않으려면 `ChatPostQuery(aggregate = ChatPostAggregate.NONE)` 를 넣으세요.
- 추천 순서(`ChatPostSort.FORYOU`)를 쓰면 화면에 보인 글을 `markSeen(posts)` 로 알려 주세요.

## 13. 채팅 · 피드 화면 키트

채널 목록 · 대화 · 채널 정보 · 활동 피드 화면을 Jetpack Compose 로 만들어 두었습니다. 한국어 · 영어 · 일본어 · 중국어(간체 · 번체), 밝은 화면과 어두운 화면을 지원합니다. Kotlin 2.0 이상이 필요합니다.

```kotlin
dependencies {
    implementation("im.onecloud:onesdk-android-chat-ui:1.1.0") // onesdk-android 도 함께 들어옵니다
}
```

```kotlin
import im.onecloud.onesdk.chat.ui.*

ChatTheme(
    // 강조색 하나를 주면 누른 색 · 글자색 · 옅은 바탕을 읽기 좋은 색으로 함께 맞춥니다
    colors = (if (isSystemInDarkTheme()) ChatColors.Dark else ChatColors.Light).withAccent(Color(0xFF0B7A5B)),
    image = { url, modifier -> AsyncImage(url, null, modifier) }, // 앱이 쓰는 이미지 라이브러리. 없으면 사람은 이름 첫 글자로 보입니다
) {
    ChatMessengerScreen(chat)                     // 목록 → 대화 → 채널 정보
    ChatFeedScreen(chat)                          // 내 타임라인. 피드 하나는 feedId = "group:hiking"
}
```

| 화면 | 하는 일 |
| --- | --- |
| `ChatMessengerScreen` | 아래 세 화면을 함께 담은 메신저. 기기의 뒤로 가기를 처리합니다. 연 채널의 ID 는 `onChannelChange` 로 알려 주고(목록이면 `null`), `channelId` 로 채널을 열어 줄 수 있습니다 |
| `ChatChannelListScreen` | 내 채널 목록과 찾기(채널 이름과 메시지), 보관한 대화. 길게 누르면 고정 · 알림 · 보관. `onOpen`, 찾은 글을 눌렀을 때는 `onOpenMessage`(채널, 글 번호) |
| `ChatConversationScreen` | 대화. `onBack`, 그리고 `onInfo` 를 주면 이름 칸에 정보 단추가 생깁니다. `messageSeq` 를 주면 그 글로 가서 잠깐 표시합니다 |
| `ChatChannelInfoScreen` | 채널 정보 — 알림 켜고 끄기, 고정한 글, 멤버(1:1 대화 · 신고 · 차단 · 내보내기), 나가기. `onBack` · `onOpen`(1:1 대화를 열 때) · `onLeft` |
| `ChatFeedScreen` · `ChatPostScreen` · `ChatNoticesScreen` | 활동 피드, 글 하나, 내 소식 |

- 파일을 고르면 보내기 전에 미리 보입니다(사진 · 영상의 첫 장면 · 확장자와 이름). 올리는 만큼 막대가 차고 하나씩 뺄 수 있습니다. 보낼 수 없는 파일은 올리지 않고 까닭을 알립니다.
- 받은 사진은 누르면 앱 안에서 크게 보고, 영상(`video/mp4` · `video/webm` · `video/quicktime`)은 누르면 앱 안에서 소리와 함께 재생합니다. 저절로 재생하지 않으며, 기기가 재생하지 못하는 영상은 파일로 보입니다. Android 의 `VideoView` 를 쓰므로 더 넣을 의존성은 없습니다.
- 음성 메시지는 5분까지 녹음하고(AAC, `.m4a`) 그 자리에서 듣습니다. 녹음 단추를 보이려면 **앱의** 매니페스트에 아래 권한을 적으세요. 키트는 이 권한을 스스로 넣지 않으며, 적지 않은 앱에는 단추가 없습니다. 권한은 사용자가 녹음 단추를 누를 때 묻습니다. 앱이 뒤로 가면 녹음과 재생을 멈춥니다. 콘솔의 파일 설정에서 `m4a` 나 `audio/mp4` 를 막아도 단추가 사라집니다.

  ```xml
  <uses-permission android:name="android.permission.RECORD_AUDIO" />
  <uses-feature android:name="android.hardware.microphone" android:required="false" />
  ```

- 링크 카드와 그 그림은 `https` 주소만 씁니다. 그림은 앱이 준 `image` 로 그리고, 없으면 키트가 직접 받습니다.
- 화면 이동을 앱의 내비게이션에 맡기려면 `ChatMessengerScreen` 대신 화면을 하나씩 넣습니다. 붙고 끊는 것, 읽음, 실시간 연결은 화면이 알아서 합니다.
- 색은 `LocalChatColors`, 글자 크기 · 간격 · 모서리 · 글꼴은 `LocalChatScale` 로도 바꿀 수 있습니다.
- 권한이 없는 일의 단추는 보이지 않습니다. 글은 늘 글자로만 보이고 `http(s)` 주소만 누를 수 있습니다.
- 말을 바꾸려면 앱의 `strings.xml` 에 같은 이름(`onesdk_chat_…`)을 넣으세요.
- `Scaffold` 안에 넣어 시스템 막대를 이미 피했다면 `insets = WindowInsets(0)` 을 넣으세요.

## 14. 샘플 앱

[`sample/`](sample) 은 클라우드챗 샘플 앱입니다. 한국어와 영어로 나옵니다.

| 탭 | 보여 주는 것 |
| --- | --- |
| 채팅 | 화면 키트의 `ChatMessengerScreen` 으로 만든 메신저 |
| 라이브 | 영상과 채팅이 있는 라이브 방송. 키트를 쓰지 않고 `ChatChannel` 만으로 직접 그립니다 |
| 피드 | 화면 키트의 활동 피드. 콘솔에서 피드를 켜면 나옵니다 |
| 디자인 | 강조색 · 테마 · 모서리 · 글자 크기를 바꾸며 미리 보고 코드를 복사합니다 |

먼저 예제 서버(콘솔 **클라우드챗 → 연동 → 예제 앱 받기**)를 켭니다. 서버 API 키는 이 서버에만 두고, 앱은 사용자 토큰만 받습니다. Android Studio 로 `onesdk-android` 를 열어 `sample` 을 실행하거나 명령으로 설치합니다.

```bash
cd onesdk-android
./gradlew :sample:installDebug
```

- 이름을 넣고 들어가면 됩니다. 다른 기기에서 다른 이름으로 들어가면 서로 대화할 수 있습니다.
- 예제 서버의 주소는 에뮬레이터에 맞춘 `http://10.0.2.2:8080` 이 들어 있고, 들어가기 화면에서 바꿀 수 있습니다. USB 로 연결한 폰에서는 `adb reverse tcp:8080 tcp:8080` 을 한 뒤 `http://localhost:8080` 을 넣으세요.

## 빌드 · 시험(SDK 개발)

```bash
cd onesdk-android
./gradlew assembleRelease testDebugUnitTest publishToMavenLocal   # :onesdk 와 :onesdk-chat-ui
```

`local.properties` 에 `sdk.dir`(Android SDK 경로)이 필요합니다.
