# 변경 내역

## 1.1.0 — 2027-01-02

- 파일 첨부: 보낼 수 있는 확장자와 막는 확장자(`ChatMe.fileExtensions` · `fileBlockedExtensions` · `fileLimits`), 올리기 전에 서버와 같은 규칙으로 보는 `fileProblem` · `fileExtension` 추가. 화면 키트는 보낼 수 없는 파일을 올리지 않고 까닭을 알리며, 보내기 전 미리 보기와 올리는 진행, 앱 안에서 크게 보는 사진, 앱 안에서 재생하는 영상이 생겼다(대화 · 피드 · 댓글)
- 투표(`ChatSendOptions.poll` · `ChatMessage.poll` · `voted`, `ChatChannel.vote` · `closePoll`), 전달(`ChatChannel.forward` · `ChatMessage.forwarded`), 링크 미리 보기(`ChatMessage.preview`), 음성 메시지의 길이와 소리 모양(`ChatFile.durationMs` · `waveform`), 채널 고정 · 보관(`ChatChannel.star` · `archive`, `ChatMembership.starred` · `archived`, `ChatClient.archivedChannels`), 내 대화 전체에서 글 찾기(`ChatClient.search`) 추가. `ChatClient.channels` 는 고정한 채널이 먼저 오고 보관한 채널은 빠진다
- 화면 키트에 투표 만들기와 투표하기, 음성 메시지 녹음과 듣기, 링크 카드, 전달, 채널 메뉴(고정 · 알림 · 보관)와 보관한 대화, 대화와 메시지 찾기 추가. `ChatConversationScreen` 에 `messageSeq`, `ChatChannelListScreen` 에 `onOpenMessage` 추가. 녹음 단추는 앱이 매니페스트에 `RECORD_AUDIO` 를 적었을 때만 보인다
- 글을 빠르게 이어 보낼 때 저장된 순서가 바뀔 수 있던 것을 고침. 앞 글을 서버가 받은 뒤에 다음 글을 보낸다
- 안 읽은 수가 늦게 온 알림 때문에 되돌아가거나 빠지던 것을 고침

## 1.0.0

첫 공개.

- 채팅 `ChatClient`(`im.onecloud.onesdk.chat`): 채널 목록 · 안 읽은 수 · 채널 만들기와 찾기 · 차단과 음소거, 글 보내기(실패하면 다시 보내기) · 고치기 · 지우기 · 반응 · 답글 · 고정 · 찾기 · 신고 · 입력 중 · 읽음 · 멤버 · 운영 · 파일. 끊기면 이어받고, 앱이 앞으로 나오거나 네트워크가 돌아오면 바로 다시 붙는다. 음성 · 영상은 들어 있지 않고 걸려 온 전화와 통화 상태만 알려 준다
- 활동 피드 `ChatClient.feeds`: 타임라인 · 둘러보기 · 피드의 글(실시간), 글쓰기 · 공유 · 반응 · 저장 · 댓글 · 팔로우 · 관심 태그 · 내 소식 · 파일. 반응과 저장은 바로 보이고 거절되면 되돌린다. `ChatMe.feeds` 추가
- 화면 키트 `im.onecloud:onesdk-android-chat-ui`(Jetpack Compose): 채널 목록 · 대화 · 활동 피드 · 글 하나 · 내 소식
- 의존성 `com.squareup.okhttp3:okhttp:4.12.0` 추가(Android 에 WebSocket 이 없어서), 권한 `ACCESS_NETWORK_STATE` 추가
- 화면 키트에 메신저 하나로 묶은 `ChatMessengerScreen` 과 채널 정보 `ChatChannelInfoScreen`(알림 · 고정한 글 · 멤버 · 나가기) 추가. `ChatConversationScreen` 에 `onInfo`, 강조색 하나로 나머지 색을 맞추는 `ChatColors.withAccent` 추가
- 샘플 앱 `sample/`(채팅 · 라이브 방송 · 피드 · 디자인) 추가
- `OneSDK.init` · 사용자(`setUserId` · `setProfile` · 태그 연산) · 이벤트(`track`, 커머스 4종) · 수신 동의
- 파일 큐(최대 1,000개) · 묶음 전송 · 지수 백오프 · `Retry-After` · 원격 설정
- 자동 수집: `$first_open` · 세션 · 화면 · 알림 열림, 직접 보내는 화면 조회 `trackScreen`
- FCM 푸시: 토큰 등록, 이미지 · 버튼(최대 3개) 알림, 수신 · 열림 보고, Android 13 알림 권한
- 인앱 메시지: 모달 · 바텀 시트 · 전체 화면 · 배너 · HTML, "다시 보지 않기"
- 웹뷰 브리지 `OneSDKBridge` — 웹 SDK 의 `{ method, args: [...] }`(순서 배열)과 이름 객체 모두 처리
- Kotlin 1.9 이상 앱에서 사용 가능(apiVersion · languageVersion 1.9, kotlin-stdlib 1.9.24)
