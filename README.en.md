# OneSDK for Android

[한국어](README.md) · English

OneMessage SDK for Android. It connects app push (FCM), in-app messages and event collection in one step. It also includes the OneCloud chat client ([11. Chat](#11-chat)).

- Package: `im.onecloud.onesdk` · Maven coordinates `im.onecloud:onesdk-android:1.1.0`
- minSdk 21 · compileSdk 36 · Supports both Kotlin and Java (the public API uses `@JvmStatic`)
- Your app needs Kotlin 1.9 or later (the metadata and standard library target 1.9, for older toolchains such as React Native)
- Dependencies: `firebase-messaging` · `androidx.core` · `androidx.lifecycle-process` · `okhttp` 4.12 (for the chat WebSocket) (Compose is not required)

## 1. Installation

### Gradle

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        mavenLocal() // From the local repository until the Maven Central release
    }
}

// app/build.gradle.kts
dependencies {
    implementation("im.onecloud:onesdk-android:1.1.0")
}
```

Until the SDK is released on Maven Central, publish it from this folder to your local repository (`~/.m2`) and use it from there.

```bash
cd onesdk-android
./gradlew :onesdk:publishToMavenLocal      # Windows: .\gradlew.bat :onesdk:publishToMavenLocal
```

### Firebase (FCM) setup

Push arrives through FCM. The SDK includes `firebase-messaging`, but **your app sets up the Firebase project.**

1. Register your Android app in the Firebase console and put `google-services.json` in `app/`.
2. Apply the google-services plugin.

```kotlin
// Root build.gradle.kts
plugins { id("com.google.gms.google-services") version "4.4.2" apply false }
// app/build.gradle.kts
plugins { id("com.google.gms.google-services") }
```

3. In the console, go to **Messages → Settings → Channels → Android app push (Firebase)** and upload the Firebase service account JSON.

Without the Firebase setup, the SDK only logs a warning. Events and in-app messages work, but push does not.

## 2. Getting started (3 lines)

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        OneSDK.init(this, "omk_pub_…") // Client key from the console under Integrations
    }
}
```

- Do not put the server API key (`omk_srv_…`) in your app. If you do, the SDK does not start.
- Methods called before `init()` are queued and run after `init()`. You can safely call any method from any thread. Handlers are called on the main thread.

To change the settings:

```kotlin
OneSDK.init(
    this, "omk_pub_…",
    OneSDKConfig.builder()
        .flushIntervalMs(10_000)      // Send interval (1-60 seconds)
        .maxBatchSize(50)             // Items per request (1-100)
        .maxQueueSize(1_000)          // Maximum items stored on the device
        .sessionTimeoutMs(30 * 60_000)
        .autoTrack(true)              // Auto-collect sessions, screens, notifications, first open
        .inAppEnabled(true)
        .requestPushOnInit(false)     // true asks for notification permission on the first screen (Android 13+)
        .logLevel(LogLevel.DEBUG)
        .build(),
)
```

Java:

```java
OneSDK.init(this, "omk_pub_…", OneSDKConfig.builder().logLevel(LogLevel.DEBUG).build());
```

## 3. Users and events

> `setUserId` alone does not link the device to a member. After sign-in, send the value of `OneSDK.getDeviceId()` to your server. Your server must check the sign-in and call `POST /v1/device-identity` with the server API key. Only then can you send messages by member ID. On sign-out, send `userId` as `null` from your server. [User identification guide](https://docs.onecloud.im/en/message/sdk/#identify-users)

```kotlin
OneSDK.setUserId("user_123")                 // Sign in
OneSDK.setUserId(null)                       // Sign out (or OneSDK.reset())
OneSDK.setProfile(Profile(email = "a@b.com", phone = "01012345678", name = "Kim Haneul"))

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
OneSDK.setConsent(ConsentChannel.SMS, true)  // Marketing consent
```

Standard commerce events:

```kotlin
val knit = Product("sku_1", name = "Knit sweater", price = 39000.0, quantity = 1, currency = "KRW")
OneSDK.trackProductViewed(knit)                                   // product_viewed
OneSDK.trackCartItemAdded(knit)                                   // cart_item_added
OneSDK.trackCheckoutStarted(Order("o_1", 39000.0, "KRW", listOf(knit)))   // checkout_started
OneSDK.trackOrderCompleted(Order("o_1", 39000.0, "KRW", listOf(knit)))    // order_completed
```

Event names can contain English letters, numbers, `_` `-` `.` (128 characters). Names that start with `$` are reserved for the SDK.
Collected automatically: `$first_open` · `$session_start` · `$session_end` · `$screen` (Activity name) · `$push_opened`.

If one Activity holds several screens (Compose, Fragment), send the screen name yourself.

```kotlin
OneSDK.trackScreen("ProductDetail", mapOf("productId" to "sku_1"))
```

## 4. Push

Push works without extra setup. `OneSDKMessagingService` in the SDK manifest registers the token and shows OneMessage notifications.

```kotlin
// Notification permission (Android 13+). 12 and below need none, so you get the current state
OneSDK.requestPushPermission(activity) { granted -> }
OneSDK.isPushEnabled()
OneSDK.setPushSubscribed(false)  // Turn off your in-app "receive notifications" setting

// A notification was tapped (also delivered on registration if the tap started the app)
OneSDK.onNotificationOpened { n -> n.url; n.actionId; n.data }

// A notification arrived while the app is in front. It shows only if you call display()
OneSDK.onNotificationReceived { event ->
    if (!isChatScreen) event.display()
}
```

- Notification channel: `onesdk_default` by default (created if missing). If the message has a channel ID, that channel is used (create it in your app beforehand).
- Icon and color: inside `<application>` in your manifest

```xml
<meta-data android:name="im.onecloud.onesdk.notification_icon" android:resource="@drawable/ic_stat_notify" />
<meta-data android:name="im.onecloud.onesdk.notification_color" android:resource="@color/brand" />
```

### If your app already has a FirebaseMessagingService

Only one service is called for the same action (MESSAGING_EVENT). Your service (priority 0) comes before the SDK service (-100), so pass the calls on to the SDK from your service.

```kotlin
class MyMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        OneSDK.setPushToken(token)
        // Your app's existing handling
    }
    override fun onMessageReceived(message: RemoteMessage) {
        if (OneSDK.handleRemoteMessage(this, message)) return // The SDK handles OneMessage notifications
        // Your app's other push handling
    }
}
```

You can also extend `OneSDKMessagingService`, override `onUnhandledMessage` and `onNewPushToken`, and declare it in your app manifest.

## 5. In-app messages

The SDK fetches messages automatically when the app comes to the front, after an event and on screen changes, and shows them over the current Activity (modal, bottom sheet, full screen, top or bottom banner, HTML).

```kotlin
OneSDK.showInApp("promo_tab")   // Fetch directly (the same trigger once per 2 seconds)
OneSDK.pauseInApp()             // Block on screens such as payment
OneSDK.resumeInApp()
OneSDK.onInAppAction { action -> // When the button action is custom
    if (action.name == "open_coupon") openCoupon(action.data)
}
```

Inside an HTML in-app message you can use `window.OneSDKInApp`:
`track(name, props)` · `setTags(tags)` · `openUrl(url)` · `close(days?)` · `requestPush()` · `action(name, data)`.

## 6. WebView bridge

To send events as the same user from a web page inside your app, attach the SDK before you load the page (only to your own trusted pages).

```kotlin
OneSDK.attachWebView(webView)
webView.loadUrl("https://shop.example.com")
```

If the web page has the OneSDK web SDK, it finds the bridge by itself and passes user, event, tag, profile, consent and push calls to the app
(you have nothing else to do). To call the bridge directly:

```js
// Web page
if (window.OneSDKBridge) {
  // Unified call, same shape as the web SDK and iOS. args is an ordered array or a named object
  OneSDKBridge.postMessage(JSON.stringify({ method: "track", args: ["cart_viewed", { total: 39000 }] }));
  OneSDKBridge.postMessage(JSON.stringify({ method: "track", args: { name: "cart_viewed", props: { total: 39000 } } }));

  // Individual calls. Pass objects and arrays as JSON strings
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

Unified call methods: `setUserId [userId]` · `track [name, props]` · `trackScreen [name, props]` · `setTags [tags]` ·
`updateTags [ops]` · `removeTags [keys]` · `setProfile [profile]` · `setConsent [channel, granted]` ·
`setPushSubscribed [subscribed]` · `requestPushPermission []` · `showInApp [trigger]`.

## 7. Privacy

```kotlin
OneSDK.optOut(true)   // Stop collecting and sending, delete queued items (kept on next launch)
OneSDK.optOut(false)
OneSDK.reset()        // Sign out: clears the user ID (keeps the device ID)
OneSDK.getDeviceId()  // Device ID, kept until the app is uninstalled
```

## 8. How it works

- Events go into a file queue on the device (up to 1,000, kept across restarts). The SDK sends them in batches on an interval (10 seconds by default), at a count (50 by default) and when the app goes to the background.
- The SDK retries network errors and 5xx responses with exponential backoff (from 1 second up to 5 minutes, ±20%). On 429 it follows `Retry-After`. On any other 4xx it drops the batch and logs an error.
- At startup it registers the device with `/v1/sdk/init`, then receives and applies the server settings (send interval, whether in-app messages are on, and so on).
- A session ends after 30 minutes without activity.

## 9. ProGuard / R8

The SDK includes consumer rules (`consumer-rules.pro`), so you do not need to add any.
(They keep the message receiving service and the WebView `@JavascriptInterface` methods.)

## 10. Troubleshooting

| Symptom | What to check |
| --- | --- |
| The log says "Firebase 가 초기화되지 않아…" (Firebase is not initialized) | `google-services.json` · the google-services plugin is applied |
| Notifications do not arrive | Notification permission (Android 13+) · `isPushEnabled()` · the FCM service account in the console · whether your service calls `handleRemoteMessage` |
| The log says "초기화가 거부됐습니다(HTTP 401)" (initialization was rejected) | Client key (`omk_pub_…`) · package names allowed for the key |
| Events appear late in the console | Send interval (10 seconds by default). Use `OneSDK.flush()` to send now |
| In-app messages do not show | `inAppEnabled` · `pauseInApp()` state · "Don't show again" period · campaign targeting conditions |
| Viewing logs | Call `OneSDK.setLogLevel(LogLevel.DEBUG)`, then filter Logcat by the tag `OneSDK` |

## 11. Chat

A client for OneCloud chat. Your app draws the screens, or you use the [UI kit](#13-chat-and-feed-ui-kit). You use it separately from `OneSDK.init`.

```kotlin
import im.onecloud.onesdk.chat.*

// Return a user token made by your server, or a JWT signed with the server API key.
// Called on a background thread; the SDK does not call it again before it finishes
val chat = ChatClient(context, "kim", { userId -> api.fetchChatToken(userId) })

chat.addListener(object : ChatClientListener() {
    override fun onChannelsChanged(channels: List<ChatChannel>) = showChannels(channels) // Pinned channels first, then by latest message
    override fun onUnreadChanged(unread: ChatUnread) = showBadge(unread.messages)
})
chat.connect { me, error -> if (error != null) showError(error) }

chat.direct("lee") { channel, _ ->
    channel ?: return@direct
    channel.addListener(object : ChatChannelListener() {
        override fun onMessagesChanged(channel: ChatChannel, messages: List<ChatMessage>) = showMessages(messages)
    })
    channel.open()
    channel.send("Hello")
    channel.markRead()
}

// channel.close() when you leave the screen, chat.disconnect() on sign-out
```

- Voice and video are not included. The SDK only tells you about an incoming call (`onCall`) and the call state of a channel (`channel.info.call`).
- Do not put the chat server API key (`ocs_…`) in your app. Give the app only a user token.
- You can call methods from any thread. Callbacks and listeners run on the main thread. Lists such as `channel.messages` are created anew on every change, so you can pass them straight to a `StateFlow` or an adapter.
- A message you `send()` appears at the end of `channel.messages` right away. If it fails, it stays with `local.state` set to `FAILED`; call `channel.retry(m)` or `channel.discard(m)`. A retry does not save the message twice.
- Load earlier messages with `channel.loadOlder()`. `channel.hasMore` tells you whether there are more.
- To send a file, upload it with `channel.upload(ChatUpload.fromUri(context, uri)) { file, _ -> … }`, then send it with `send("", ChatSendOptions(files = listOf(file)))`. `channel.fileUrl(file)` gives the address to view it. The address works only for a short time, so call this each time you open the file.
- Before you upload, check that the file can be sent with `fileProblem(upload.name, upload.type, upload.size, chat.me!!.fileLimits)`. `null` means it can. Otherwise you get the reason (`TOO_LARGE` · `EXTENSION` · `TYPE`). It applies the size, type and extension limits set in the console with the same rules as the server, and the server checks again on upload. For a person with the `LIMITS_BYPASS` permission in the channel, only the size is checked (`ChatFileLimits(chat.me!!.fileMaxMb)`).
- Create a poll with `channel.send("", ChatSendOptions(poll = ChatPollInput("Where should we go?", listOf("Beach", "Mountains"))))`. The results are in `message.poll`, and the numbers of the options you chose are in `message.voted`. In `channel.vote(seq, listOf(0))`, the list you send is your whole choice, and an empty list cancels your vote. A poll closed with `channel.closePoll(seq)` cannot be reopened.
- `channel.forward(listOf(seq), otherChannelId)` forwards up to 10 messages at a time to another channel. On the receiving side, these messages have `message.forwarded` set to `true`.
- Link previews (`message.preview`) arrive only in apps where you turned them on in the console. A voice message is an audio file with `durationMs` (milliseconds) and `waveform` (0–100, up to 100 values).
- You can pin (`channel.star()`) and archive (`channel.archive()`) channels in your own list. An archived channel leaves `chat.channels` and appears in `chat.archivedChannels { page, _ -> }`. It returns to the list when a new message arrives, but a channel with notifications turned off stays archived.
- `chat.search("Jeju") { result, _ -> }` searches messages across all your conversations (2 characters or more). You get a few recent messages per channel, and the next page with `result.nextCursor`. If `result.partial` is set, some channels have so many messages that not all were searched.
- Errors are `ChatException` (`status` · `code` · `retryAfterSec`). A `status` of 0 means a network error.

The client reconnects by itself when the connection drops. When the app comes to the front or the network returns, it reconnects at once without waiting. For this, the SDK manifest adds the `ACCESS_NETWORK_STATE` permission (the user is not asked for it).

## 12. Activity feed

Posts, comments, reactions, bookmarks, follows and your notifications. It comes in the same dependency as chat (`im.onecloud:onesdk-android`), and you use it through `feeds` on `ChatClient`. It works only in apps where feeds are turned on in the console (`chat.me?.feeds?.enabled`).

```kotlin
val list = chat.feeds.timeline()                 // To browse: explore(), one feed: posts("group:hiking")
list.addListener(object : ChatPostListListener() {
    override fun onChanged(list: ChatPostList) = showPosts(list.items, list.fresh) // fresh = "n new posts"
})
list.load()                                      // More: loadMore(), show new posts: refresh(), leaving the screen: close()

chat.feeds.post(ChatCreatePost("Today's coffee beans", tags = listOf("coffee"))) { post, error -> }
chat.feeds.react(post, "❤️")                     // Shows at once, reverted if rejected. bookmark() works the same way
chat.feeds.comment(post.id, ChatCreateComment("Looks delicious"))
chat.feeds.follow("user:lee") { status, _ -> }   // PENDING if the feed must approve the follow

chat.feeds.addListener(object : ChatFeedsListener() {
    override fun onUnreadNoticesChanged(unread: Int) = showBell(unread)
})
```

- `posts(feedId)` receives new posts, edits, deletions and comments in real time. In a timeline, the list does not move when a new post arrives; only `fresh` goes up.
- A feed that you set in the console to group similar posts arrives in `groups` instead of `items`. To turn grouping off, pass `ChatPostQuery(aggregate = ChatPostAggregate.NONE)`.
- If you use the recommended order (`ChatPostSort.FORYOU`), report the posts shown on screen with `markSeen(posts)`.

## 13. Chat and feed UI kit

Ready-made Jetpack Compose screens for the channel list, conversation, channel info and activity feed. They support Korean, English, Japanese and Chinese (Simplified and Traditional), in light and dark. Kotlin 2.0 or later is required.

```kotlin
dependencies {
    implementation("im.onecloud:onesdk-android-chat-ui:1.1.0") // Also brings in onesdk-android
}
```

```kotlin
import im.onecloud.onesdk.chat.ui.*

ChatTheme(
    // Give one accent color and the pressed, text and light background colors are matched for readability
    colors = (if (isSystemInDarkTheme()) ChatColors.Dark else ChatColors.Light).withAccent(Color(0xFF0B7A5B)),
    image = { url, modifier -> AsyncImage(url, null, modifier) }, // Your app's image library. Without it, people show as the first letter of their name
) {
    ChatMessengerScreen(chat)                     // List → conversation → channel info
    ChatFeedScreen(chat)                          // Your timeline. For one feed: feedId = "group:hiking"
}
```

| Screen | What it does |
| --- | --- |
| `ChatMessengerScreen` | A messenger that combines the three screens below. It handles the device back action. It reports the ID of the open channel with `onChannelChange` (`null` on the list), and you can open a channel with `channelId` |
| `ChatChannelListScreen` | Your channel list and search (channel names and messages), archived conversations. Long-press to pin, set notifications or archive. `onOpen`, and `onOpenMessage` (channel, message number) when a found message is tapped |
| `ChatConversationScreen` | The conversation. `onBack`, and if you pass `onInfo`, an info button appears in the title bar. If you pass `messageSeq`, it goes to that message and highlights it briefly |
| `ChatChannelInfoScreen` | Channel info: notifications on and off, pinned messages, members (direct message, report, block, remove), leave. `onBack` · `onOpen` (when opening a direct message) · `onLeft` |
| `ChatFeedScreen` · `ChatPostScreen` · `ChatNoticesScreen` | Activity feed, a single post, your notifications |

- When you pick files, you see a preview before sending (photos, the first frame of videos, extension and name). A bar fills as each file uploads, and you can remove files one by one. A file that cannot be sent is not uploaded, and you are told why.
- Tap a received photo to view it large inside the app. Tap a video (`video/mp4` · `video/webm` · `video/quicktime`) to play it inside the app with sound. Videos do not play automatically, and a video that the device cannot play appears as a file. The kit uses Android's `VideoView`, so you do not need another dependency.
- Voice messages record up to 5 minutes (AAC, `.m4a`) and play right there. To show the record button, declare the permission below in **your app's** manifest. The kit does not add this permission itself, and an app without it has no button. The permission is requested when the user taps the record button. Recording and playback stop when the app goes to the background. Blocking `m4a` or `audio/mp4` in the file settings of the console also removes the button.

  ```xml
  <uses-permission android:name="android.permission.RECORD_AUDIO" />
  <uses-feature android:name="android.hardware.microphone" android:required="false" />
  ```

- Link cards and their images use only `https` addresses. Images are drawn with the `image` your app provides; without it, the kit downloads them itself.
- To let your app's navigation handle screen changes, add the screens one by one instead of `ChatMessengerScreen`. The screens take care of connecting, disconnecting, read state and the real-time connection.
- You can also change colors with `LocalChatColors`, and text sizes, spacing, corners and fonts with `LocalChatScale`.
- Buttons for actions you have no permission for are hidden. Messages are always shown as plain text, and only `http(s)` addresses can be tapped.
- To change the wording, add strings with the same names (`onesdk_chat_…`) to your app's `strings.xml`.
- If you placed a screen inside a `Scaffold` that already avoids the system bars, pass `insets = WindowInsets(0)`.

## 14. Sample app

[`sample/`](sample) is the CloudChat sample app. It is available in Korean and English.

| Tab | What it shows |
| --- | --- |
| Chat | A messenger built with the UI kit's `ChatMessengerScreen` |
| Live | A live broadcast with video and chat. It does not use the kit and draws everything itself with only `ChatChannel` |
| Feed | The UI kit's activity feed. It appears when you turn on feeds in the console |
| Design | Change the accent color, theme, corners and text size, preview the result and copy the code |

First, start the example server (console: **CloudChat → Integration → Download example app**). Keep the server API key only on this server; the app receives only user tokens. Open `onesdk-android` in Android Studio and run `sample`, or install it from the command line.

```bash
cd onesdk-android
./gradlew :sample:installDebug
```

- Enter a name to get in. Get in with a different name on another device to talk to each other.
- The example server address is preset to `http://10.0.2.2:8080` for the emulator, and you can change it on the entry screen. On a phone connected by USB, run `adb reverse tcp:8080 tcp:8080`, then enter `http://localhost:8080`.

## Build and test (SDK development)

```bash
cd onesdk-android
./gradlew assembleRelease testDebugUnitTest publishToMavenLocal   # :onesdk and :onesdk-chat-ui
```

`local.properties` must contain `sdk.dir` (the Android SDK path).
