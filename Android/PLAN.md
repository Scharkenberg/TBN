# TBN — native Android client for theblowers.com

Status (2026-12-14): phases A and B built; C done as six review rounds; batch 7 (0.5.0) added the remaining website features; the adversarial review (captures/review) is implemented. Remaining work: the Needs owner checklist at the end.

Goal: every feature native, fast and fluid, on as many phones as possible. No WebView, no "open in browser".

## 1. Ground rules

- Lean code. No DI framework, no base classes, no abstraction without a second user, no wrappers around libraries.
- No defensive programming. Trust the server's shape; a parse or network failure throws and becomes that screen's error state. No fallbacks, retries or null-guards "just in case".
- No test suites. Protocol work is checked with the `:site` command-line runner against the live site (§5). Write a targeted test only where a bug is otherwise hard to pin down.
- Every HTTP request (API, images, video, map tiles, websocket handshake) sends this user agent, defined once:
  `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36 Edg/158.0.0.0`
- Credentials never go in code, chat or git. The runner reads `tbn.email` / `tbn.password` from the git-ignored `local.properties`, which the owner fills in.
- Saved server responses contain other members' data: keep them under a git-ignored `captures/` folder.

## 2. Platform

- `minSdk` 24 (Android 7.0), `targetSdk`/`compileSdk` 37.2. Covers ~99% of active phones.
- Why 24 and not lower: current Compose, Media3 and WorkManager need 23; 24 adds direct-reply notifications and Quick Settings tiles, has current TLS roots, and an API 24 AVD already exists on this PC to prove it. 23 would add well under 1% of devices. If a library in the first build demands more, raise it and note why.
- Nothing the web app does needs a newer API. Newer OS extras are gated with a version check and simply absent below: bubbles and conversation shortcuts (30), themed icon and predictive back (33). The photo picker falls back to the document picker by itself.
- `java.time` is missing below 26: parse server dates to epoch millis by hand in `:site`; no desugaring.
- Toolchain on this PC: SDK `C:\Program Files (x86)\Android\android-sdk` (no `ANDROID_HOME`; set `sdk.dir` in `local.properties`), build-tools 37.0.0, JDK 21, Gradle 9.9.3, AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2026.12.00 (all in the Gradle cache). For AGP 9 / SDK 37.2 build syntax, copy from the other Android projects under `C:\Users\Joe\source\repos` rather than guessing. Emulator `emulator-5554` is running; AVDs: Pixel 10a API 36.1, Pixel API 24.

## 3. Modules

```
:core      models + the interfaces features use (Members, Chat, Map, Videos, Account). Pure Kotlin.
:site      theblowers implementation: session, endpoints, HTML→model parsing, socket. Pure Kotlin/JVM, has the CLI runner.
:design    palettes, tokens (Tokens.kt), motion (Motion.kt), media (player, VideoView, MediaViewer), the component family split by kind (Badges, Buttons, Fields, Rows, Surfaces, Pickers), shared overlays (peek, PiP), and the small Android helpers more than one feature needs (Task, uploads, notification tags, save to gallery). A helper one feature alone uses lives in that feature.
:feature:shared   what several features use but is no design: the member card, the device location. The app lock lives in :feature:account.
:feature:members  :feature:profile  :feature:chat  :feature:map  :feature:videos  :feature:account
:app       navigation, wiring, notifications, background sync.
```

Features depend on `:core`, `:design` and `:feature:shared` only, never on each other; they never see HTTP, HTML or cookies. `:app` constructs the `:site` objects and passes them in. State is `StateFlow` in ViewModels.

Libraries: OkHttp, kotlinx.serialization, jsoup, Room, Coil 3, Media3 ExoPlayer, MapLibre Native, WorkManager. The socket is a small Engine.IO client on OkHttp's WebSocket, not the socket.io Java library.

## 4. Protocol reference

Base `https://www.theblowers.com/`. Three kinds of call:

- `POST api/<group>/<action>`, form-encoded → `{"version": "...", "results": {...}}`
- `POST actions.php` with form field `action=<name>` (older calls)
- `GET version5/*.php` → HTML fragment

Session: cookies `PHPSESSID`, `SERVERID`; header `X-CSRF-TOKEN`. `runtime_tokens?v=3` is a script containing `{"csrf_token":"…","login_sig":"…","signup_sig":"…"}`; a regex reads it. jQuery also sends `X-Requested-With: XMLHttpRequest`; send it too, plus `Origin`/`Referer`. Cloudflare accepts OkHttp with the Edge UA (it serves a JS challenge to .NET's client).

Login: `GET en/login` (sets the cookies), `runtime_tokens`, then `POST api/users/login` with `action=connection, connection=1, email, password, auto=1, sig` (= `login_sig`), `fp`, `js_ts, js_proof, js_nonce, csrf_token`. `fp` is the comma-joined browser fingerprint from `$_CORE.getFP()` (screen, window, timezone, languages, GPU, UA brands…); a fixed Edge/Windows string with the device's timezone is accepted. Proof: `js_ts` = now in ms, `js_proof` = (sum of the char codes of the first 10 CSRF chars) × `js_ts`, `js_nonce` = smallest n with `sha256("<csrf>_<js_ts>_<n>")` starting `000`. → `results.complete == 1`, else `error`, `error_message`. Refetch `runtime_tokens` after login. No captcha.

Own uid and logged-in check: `update_status` with an empty `user_uid` returns `user_uid` (empty when logged out). Server dates are `YYYY-MM-DD HH:MM:SS` in Europe/Paris.

The recurring pattern: one call returns ids, a second returns cards for a batch of ids.

| Feature | Calls (request fields seen) | Response |
|---|---|---|
| Members | `api/search/users` (`action=user_search4, minAge, maxAge, city, country, city_search, postcode, pumping, mobility=both, keyword, pseudo, online=0, trips, count=1, display`) → `uids[]` (up to 1000), `has_boosted, nb_results, lat, lng, country_code`. The own card leads, then `has_boosted` slots of boosted members (`null` when empty, seen 2026-12-27). `api/search/ucards` (`action=user_search4_get_cards, currentIndex, uids[]` batches of 40, `has_boosted, first_uid` = `uids[1]`) → `h` (HTML). `api/search/suggestions` | cards: HTML |
| Profile | `version5/user_profil.php?overlay&uid&v`; `api/medias/get_photos_list`; `api/users/record_visit`; `api/users/get_comments_form`; actions `send_favorite`, `addComment`, `ucard_loadMoreComments` | one `u_card` HTML + JSON photos |
| Chat list | `api/chat/get_conversations` (`action=get_conversations, order=date, keyword`; about 150 KB, 30 KB zipped, for 490 chats) → `conversations[]: uid, other_user_uid, notifications, lastMessageUid, lastMessageDate, lastMessageSenderUid, is_online, last_connection, is_favorite, is_boosted, is_moderator`. `api/chat/get_conversations_cards` (`action, uids[], users_uids[], messages_uids[], notifications[], sender_uids[]`, batches of 30) → `cards[]: uid, html`. One chat: `api/chat/get_conversations_card` (`action=chat_get_discutions_card, uid` or `user_uid`) → `conv_uid, card_html`, 0.9 KB; the card alone says everything the list does (classes `online, is_favorite, self`; `data-lastMessageDate, data-lastConnection`; `.dic_notifs`) | JSON + small HTML |
| Chat thread | `api/chat/load_base_messages` (`uid, base`) → `messages_list[]: id, user_uid, post_id, date, message, read, read_date, status, type, deleted, suspicious, reacts, is_live`; `haveMoreMessage`, `other_user_status`; newest first; `message` is HTML (quotes as `<q><b>name</b>…</q>`). Loading a thread marks it read. `load_new_messages` (`uid, new=1, last_message_id`), `load_previous_messages` (`uid, previous=1, last_message_id, last_message_post_id`). Header data: `version5/chat_conversation_box.php?conversation_uid&mode` (`div.datas` holds name, avatar, online, premium, blocked flags) | JSON |
| Chat send | `api/chat/send_message` (`uid, message, type=text, post_id=0`; a quote prefixes `[q=<post_id>]`), `send_medias`, `send_position`, `recordAudioMessage`, `delete_message`; action `conversation_archive`. After sending, the web client emits on the socket (below). Message types seen: text, image, video, audio, system. Extras: 7 reactions, reply/quote, translate, private photos, ephemeral "shorts", typing, read receipts | JSON |
| Status | `api/users/update_status` (`action=u_up3, date` = previous response's `date` or 0, `first, user_uid, get_al=, activated_discution_uid, inactif`) → `date, user_uid, total_notify, chat_notify_total, visits_notify, comments_notify, videos_comments_notify, conversations[]` (only chats with something unread, their numbers adding up to `chat_notify_total`)`: uid, other_user_uid, lastMessage_date, notifications, archive_date`, `premium_expiration, dispo_now, reload_delay` | JSON |
| Map | `api/map/bound_users` (`action=map_bound_users2, south_lat, south_lng, north_lat, north_lng, online` (2 online only, 1 + last 24 h, 3 + offline, 0 all), `minAge, maxAge, pumping, mobility`) → `users_list[]: uid, icon, lat, lng, title, avatar`; `icon` ∈ `onlineIcon, offline24Icon, offlineIcon, boostedIcon, selfIcon`. `api/map/user_infos` (`action=map_user_infos, uid`) → `card`: `div.map_card[data-user-uid]`, same inner classes as `u_card`, avatar as `.ac_avatar` background-image. Actions `map_record_position`, `map_my_position`, `map_set_ghost`, `map_get_address_lnglat`. Style: `version5/_css/map_style.php?s=map_dark3|map_light3&v=2`; tiles `maptiles.theblowers.com/data/openmaptiles.json`, glyphs `maptiles.theblowers.com/fonts/`, sprite `version5/_css/sprite_sdf_v2@2x` | JSON, vector tiles |
| Videos | `api/videos/search` (`action=user_videos_search, keyword, order=dates, visited=all, minAge, maxAge`) → `videos_list[]` (uids). `api/videos/get_cards` (`action=user_videos_getCards, uids[], week_uid`) → `cards[]: uid, html`. `api/videos/get_html_player` (`action=video_getHTMLplayer, uuid`; the media uuid is in the card's thumbnail path `gphoto/video-thumb/<uuid>_N/…`) → `html`. `api/videos/get_comments`; `version5/popins/user_video.php?overlay&uid&v`. Media: MP4 `videos.theblowers.com/<sig>_<uuid>_480.mp4` (`<video><source src>` in the player HTML; cache on the uuid) | cards HTML, MP4 |
| Visits | `api/notify/get_list`, `api/notify/get_cards`; actions `notify_read_all`, `notify_remove_item` | JSON + HTML |
| Favourites, blocklist, testimonials | actions `v5_favoritesDisplay_getList`, `v5_favoritesDisplay_cards`, `user_deblacklist`, `remove_comment` | JSON + HTML |
| Edit profile | `api/users/update`; fields `pseudo, city_search, presentation, pumping, mobility, age, serologie, twitter_name, snapchat_name, instagram_name, email, new_abango`; actions `switch_hideAge`, `enableGeoloc`, `disableGeoloc`; `api/users/update_geoloc` | form |
| Albums | actions `v5_getAlbumsDatas`, `user_to_avatar`, `photos_toPrivate`, `privatePhotos_toPublic`, `user_rotate_photo`, `user_remove_photo`, `privatePhotos_add/remove/checkSpace`; upload `version5/_js/plupload/upload.php` | |
| Settings | action `user_reglages_update`; fields `notify, can_relance, chat_sound, pushNotifs, show_premium, daltonien, lang_id, third_party_cookies`; links for invisible mode, suspend, delete, `en/export-datas` | form |
| Misc | actions `setDispoNow`, `setDiscretMode`, `activate_boost`, `get_share_link`; labels `api/lang/get_labels` | |

Member card markup (list and profile share it): `li.u_card[data-uid][data-user-uid]` with state classes (`online`, `last24h`, `offline`, `is_premium`, `true_premium`, `is_certified`, `is_favorite`, `is_new`, `no_photo`, `self`); search batches also contain ad cards `div.u_card.pub` without `data-user-uid`; `.uc_comments` holds its own `.uc_name`, so scope name/age to the first one; inside: `.uc_avatar img`, `.uc_nbPhotos`, `.uc_loc .uc_city`, `.uc_name .pseudo`, `.age`, `.uc_prefs .uc_pref.pumping|.mobility|.serologie`, `.uc_presentation .pTxt`, `.last_connection_date`, `.uc_sns a`, `.uc_comments .comment_card`, gallery `.uc_sg_photo[data-uid]` (`.is_video`). Conversation card: `div.di_card[data-uid][data-user-uid][data-lastmessagedate][data-lastconnection]` with `.pseudo`, `.age`, `.dic_avatar` (background-image), `.dic_message` (contains `.dic_read_infos`, the read-receipt label of one's own last message), `.dic_date`. Video card: `div.uv_card[data-uid][data-user-uid][data-thumbs]` with `.duration`, `.thumbsCtn` (background-image), `.uv_title`, `.uv_note`, `.uc_user` (`.online`, `.pseudo`, `.age`).

Images: WebP on `static.theblowers.com/gphoto/<kind>/<id>/medium.webp?ts&sig&uuid`. The query is a signature; cache on host + path.

Socket: Socket.IO 4.8.1, Engine.IO 4: `wss://socket.theblowers.com/socket.io/?EIO=4&transport=websocket`. `api/chat/get_node_token` (no fields) → `token, expiration` (unix seconds); refetch 30 s before expiry. Own channel `lespompeurs|U|<own uid>`. Every emit carries `memberUID` (own uid), `site_name: "lespompeurs"`, `token`, `expiration`. On connect emit `subscribeChannel {channelID}`, get `subscribeChannel:success`; server sends `notificationsUpdated {type, memberUID, vars}` and `globalMessage`. After `send_message` the web client emits `notificationsUpdated {channelID: "lespompeurs|U|<other user uid>", type: "chat_message_sent", vars: null}`. Typing travels only on the socket: while composing, at most every 4 s and only if the other member is online, emit `type: "chat_writing", vars: null` to their channel; on receiving one from the open thread's member, show "typing" for 11 s. Read receipts: after loading new incoming messages emit `type: "chat_read", vars: {last_message_id}`; on receiving it, mark own messages up to that id as read. Other chat types: `chat_message_deleted, chat_new_react, chat_new_translation, chat_short_read`. Framing: open `0{sid, pingInterval, pingTimeout}`, connect `40`, event `42["name", data]`, server ping `2` → pong `3`.

Phase B findings:
- Profile overlay `version5/user_profil.php?overlay&uid&v=1` (likely records a visit) → one `div.u_card` with `.uc_extsPhoto` gallery, `.uc_sns a` (linked accounts, by class `uc_twitter_name`, `uc_instagram_name`, `uc_snapchat_name`; on no card, so cards show those kept from opened profiles in the database, `SocialEntity`), `.uc_pref.serologie`, `comment_card`s (`data-id, data-user-uid`, `.cc_avatar`, `.cc_message2`, `.cc_date`). Photos: `api/medias/get_photos_list` (`action=v5_get_photos_list, user_uid`) → `list[]: path, uid, type`. More testimonials: action `ucard_loadMoreComments` (`user_uid, startIndex`) → `cards_html, has_more`. Comment form: `api/users/get_comments_form` (`action=ucard_loadCommentsForm, user_uid`) → `can_comment, form_html`; post action `addComment` (`uid, message`). Favourite toggle: action `send_favorite` (`to_uid`) → `status`. Expanding a card in the web list calls `api/users/record_visit` (`action=urv, uid`) and emits socket `visit`; the app's inline expansion does not.
- Videos: comments `api/videos/get_comments` (`action=user_video_get_comments, uid`) → `html_comments` (`comment_card.video_comment_card` with `.stars .bar` width % = rating×20, `.cc_message`), `html_note` ("3 grades • 322 views • Yesterday"), `titleV5`. Rate: action `user_videos_set_note` (`uid, note` 1–5 required, `comment` ≤150 optional), then socket `video_comment_sent` to the video owner with the response as `vars`. Search options: `order` ∈ `dates, notes, distance`; `visited` ∈ `all, not_visited, visited, my_videos`.
- Visits: `api/notify/get_list` (`action=notify_get_list, type=visits, only_online`) → `items_list[]` ids; `api/notify/get_cards` (`action=notify_get_cards, type, ids[]`) → `html` of `div.notify_card[data-id][data-user-uid]` (`.ac_avatar`, `.uc_name`, `.uc_city`, `.ac_published_date`, classes `read/unread`, presence). Remove: action `notify_remove_item` (`type, id`, premium); read all: `notify_read_all` (`type`).
- Favourites / blocklist: action `v5_favoritesDisplay_getList` (`type` = `favoris|blacklist`, `filter` = `to` (mine) | `from` (of me), `keyword`) → `resultList` (comma-separated uids), `nb_to, nb_from`; action `v5_favoritesDisplay_cards` (`type, filter, uids[]`) → `html` (same `notify_card`). Unblock: action `user_deblacklist` (`uid`).
- Chat: image messages carry `photo_url` (signed thumb) and `message` = `[photo:<conv>|<id>]` or `[short:<conv>|<id>]` (expiring); audio `[audio:x|id]` → `files/chat_audio_messages/<id>.mp3`. Delete: `api/chat/delete_message` (`post_id, uid, uri` = `<conv>/<id>` for photos), then socket `chat_message_deleted`. Archive: action `conversation_archive` (`uid`). Conversation for a member: `version5/chat_conversation.php?overlay&vars=0|<user_uid>` → `form.chat_conversation_form[data-uid]` (existing or new).
- Account: edit form at `en/edit-profile` (`#inscription_form`, `.line > label`), save `api/users/update` (`action=user_informations_update`, all fields incl. hidden `city, country, postcode`, `email`, empty `new_abango(_confirm), phone, mobile`, plus the login proof `fp, js_ts, js_proof, js_nonce, csrf_token`). Enums: `pumping` ∈ `pump, pumped, both`; `mobility` ∈ `move, recieve, both`. Settings at `en/edit-profile/reglages` (`#reglages_form`, all selects), save action `user_reglages_update` (+ `can_mail=0`). Available now: action `setDispoNow` (`status` 0/1); current value `dispo_now` in `update_status`.
- Albums: action `v5_getAlbumsDatas` → `avatar_uid, avatar_path, photos_public[], photos_private[]` (`uid, thumbnail, type, video_uuid, title, …`). Actions with `file_uid`: `user_to_avatar`, `photos_toPrivate`, `privatePhotos_toPublic`, `user_remove_photo`, `privatePhotos_remove`. Upload: multipart POST `version5/_js/plupload/upload.php` (`name, chunk, chunks, upload_uid, file`) → `cleanFileName`, then action `v5_addAlbumsData` (`type` public/private, `filename, original_name, is_video, title`).
- Members search (from `version5/popins/usersSearchFilter.php`): `online` 0 = suggested, 1 = online, 4 = new, 2 = all (3 = favourites). Looking-for checkboxes `pump`, `pumped`, `both`: one or two selected → sorted and joined with `/` (`both/pump`, `pump/pumped`), none or all → "". Mobility `move` / `recieve`, both or none → `both`. `pseudo` = username. `city` + `country` (any non-empty country works; the server geocodes the city text) and `city_search` = city; an empty country clears the city.
- Session state: an API call without a valid session returns `results.error = "connection_needed"`; other failures put a message in `results.error` / `error_message`.
- Status polling: the site sends `update_status` with `first=true` only on page load and `inactif=1` after an hour without user input. The app sends `inactif=1, first=false` from background work.
- Invisible mode: every page's `<body>` carries class `invisible` (the own card's presence class is session-dependent and unreliable).
- Uploads: plupload with `chunk_size: '1mb'`, one unique `name` for all chunks; the last reply carries `cleanFileName`. `v5_addAlbumsData` returns only `complete` (no file id); videos are processed for a few minutes after upload.
- Engine.IO handshake `0{pingInterval, pingTimeout}`: no ping within their sum means the connection is dead; `subscribeChannel:success` confirms the channel.
- Events come from the sender's own device, so a sender without a socket sends none. The site's page makes up for it by asking `update_status` every 2 min (35 s without a socket), and so does the app in front. Further types: `blocked` / `unblocked` (vars null; the receiver posts `api/users/refresh_blocked`, `action=refreshBlockedUsers`, and drops the chat), `chat_new_translation` (`conv_uid, post_id, translation`, after translating an own message). `chat_new_react` carries `other_user_pseudo` (who reacted) and `type` ∈ `message, photo, video`, which the receiving page puts into words.
- Member cards carry `is_boosted` / `is_moderator` as classes, map markers `boostedIcon`; the map card has neither. `is_moderator` / `is_boosted` chats head the list (only `get_conversations` tells, not the card). `suspicious` = 1 on a message of a member with `other_user_new` = 1 (in `chat_conversation.php`) brings a warning.
- Left out: `chat_getLastReadedMessages` (a base load tells the same).
- Expiring media ("shorts"): private photos sent with `api/chat/send_medias` (`uid, isShorts=1, medias[]` = album file uids); no timer options exist on the web. Message `[short:<conv>|<id>]`; viewed when the message `status == "read"`, live via socket `chat_short_read` (`vars.post_id`), which the receiver emits on opening it, after `api/chat/set_short_read` (`conversation_uid, post_id`) has told the site. An empty gallery popin: the site no longer has the photo. Full-size URL: `version5/popins/user_galerie.php` popin `data-filePath` (videos: `get_html_player`). Older messages: `load_previous_messages` needs `last_message_post_id` = oldest `post_id`. Read ticks in the list: `.dic_read_infos` without class `not_read`. Thread presence: `other_user_status` ∈ `online, 24h_online, offline`.
- Invisible: actions `set_invisible` / `set_visible`; current state = own card in `api/search/ucards` has class `offline` (the site keeps no flag in `update_status`).
- Location: map display mode `api/map/update_self_display_mode` (`mode` ∈ `real, approximative, ghost`), current value = `.selected` option in `version5/popins/mapSelfDisplaySetting.php`. Device location: `api/users/update_geoloc` (`lat, lng, set_use_geoloc=1`) → `displayCity`; off: action `disableGeoloc`. Fixed position: action `map_record_position` (`lat, lng`) → city.

Before implementing an endpoint whose request fields are not listed, capture them from the logged-in Edge session (Claude in Chrome tools; a jQuery `ajaxComplete` hook that logs URL, field names and response shape works well). Reading is fine; do not message or visit other members to test — use the owner's own profile and already-read conversations.

## 5. Phases

### A — feasibility

Each step ends with something visibly working; commit after each.

1. **Skeleton.** `git init`, `.gitignore` (`local.properties`, `captures/`, build output), Gradle wrapper, version catalog, the modules from §3, an empty Compose activity running on the emulator and on the API 24 AVD.
2. **Session** (`:site`). OkHttp client with a persistent cookie jar and one interceptor for UA / CSRF / XHR headers; login; the response envelope. CLI runner: `gradlew :site:run --args="<command>"` (read-only commands join with commas in one run, e.g. `members,map,videos,album`, each printing its time), each command calls the live site and prints parsed models (`login`, `conversations`, `members`, …). Done when `conversations` prints the list. This settles whether Cloudflare accepts OkHttp; if it does not, stop and report — do not build workarounds.
3. **Members.** Search + card parsing in `:site` (runner command first), then the list screen: paged grid, Coil images, pull to refresh.
4. **Chat.** Conversation list, one thread, the socket, send text. Room for conversations and messages. Done when a message sent from Edge appears in the app without polling, and one sent from the app appears in Edge.
5. **Map.** MapLibre Native with the site's style; OkHttp client handed to MapLibre for the UA; users as one GeoJSON source with circle/symbol layers; refetch on camera idle; tap → `user_infos`.
6. **Video.** Video list and ExoPlayer playback through OkHttp, shared disk cache.

Report after A: what worked, what the protocol required that §4 does not mention, cold-start time and APK size.

### B — towards usable

Profile; full chat (media, audio, position, reactions, reply, delete, private photos, shorts, typing, read receipts, archive, search); visits; favourites; blocklist; testimonials; notifications with direct reply plus background sync (`update_status` every 15 min via WorkManager; optional foreground-service socket for instant delivery); edit profile; albums and upload; settings; video search, comments, ratings; search filters; available-now tile; share-to-chat.

### C — polish (done as review rounds 1–6)

Reliability (sockets, session loss, uploads, paging), website parity (profile/chat/video/settings actions), resources and cache (explicit cache sizes, cold start from cache, DB windowing), fluidity (tab state, transitions, launch), design and accessibility (tokens, component family, WCAG AA palettes, font scale, icons), energy (event-driven polling, gated reconnects, sync guards). Still open: baseline profile (needs a macrobenchmark module), release signing with a real key.

### Backlog

- Webcam: switched off on the site (Dec 2026: its button hidden by CSS, `confirm_webcam_request.php` only closes itself, no call code served). A request is a plain message in its words (`WEBCAM_REQUEST`), with Accept and Refuse as replies; a call would need a service of our own.
- Premium purchase, boost purchase, Google/Apple sign-in, sign-up.

## 6. Efficiency

- Never load a page. A list refresh is a few KB instead of 520 KB.
- Start from Room; fetch only changes (`load_new_messages`, uid diff against cached cards).
- News (`News.kt`): one handler for socket events, what the status found and own sends reads just the changed chat (0.9 KB) into the cache and makes the toast or notification; the whole list is read at start, after a gap in the connection, on pull, when shown after 2 min and every 5 min while it shows: the status names unread chats only, so online dots, read ticks no event told and chats deleted elsewhere come from here.
- Answers are parsed off the main thread, inside `:site` (`parsing`).
- Foreground: one websocket. `update_status` (6 KB zipped) on coming to the front (when the socket stands, at most 1.5 s later), at every reconnect and every 2 min, 35 s without the socket, as the site does; it also keeps the user online there. The unread badge is the sum of the cached chats. Closed when the app is backgrounded unless the Live messages service runs.
- Timers that exist, and why: in front, the status every 2 min (35 s without the socket), the open thread's card every 2 min and the shown chat list every 5 min; socket watchdog (pingInterval + pingTimeout after the last ping); reconnect backoff 5 s → 2 min, only while a network is up; typing reset (11 s, one-shot); player progress (500 ms, only while playing); player controls auto-hide (3 s, one-shot); notice auto-clear (3 s, one-shot).
- Push (`Push.kt`, `SitePush.kt`, off by default): the site's own Firebase pushes without the Firebase library. Play services gives an address for the site's VAPID key, Google's web endpoints turn it into the token a browser would have (settings from the site's page), `actions.php` takes it (`firebase_registerToken`, `firebase_editActviated`). The content is encrypted for keys thrown away at once: a push only runs `checkAndNotify`. While one came in the last day the periodic check is hourly and there is no burst; otherwise all goes on as without push. Renewed weekly.
- Background: WorkManager every 15 min plus a 2/4/8 min burst after leaving the app; constraints network connected + battery not low; skipped when notifications are off or no session is stored; a message during a burst keeps the running chain. One run with nothing new = one `update_status` (inactif=1).
- Live messages: foreground service (remoteMessaging), only with notifications allowed, no wake lock; Doze may defer the socket; nothing requests a battery-optimisation exemption.
- Measured (round 6, API 36 emulator): idle tabs draw 0 frames in 30 s; one background sync run = 1 request (`update_status`, ~7 KB down, ~1.3 KB up, ~0.2 s job time); Live messages, 10 min screen off = 1 socket held (no reconnect), 3.2 s CPU, 13.7 KB over Wi-Fi (the 25 s engine.io ping: ~24 ping/pong pairs ≈ 120 packets, most of the traffic), no app wake locks.
- `update_status` answers `{"error":1}` when no one is signed in (fresh install, or a jar without the login cookie `lp_al_c2`); resume treats that as signed out and shows the login screen. `connection_needed` together with `error_fields` concerns that one call only and no longer signs the app out.
- Map markers are GPU layers, not views. Video thumbnails only until tapped.
- Images requested at display size, hardware bitmaps, no animation in lists.
- Under the battery saver (`batterySaver`, iOS Low Power Mode) what only keeps statuses and places up to date runs at a third of the pace (`pace`: map area, open card, member list's presence, open chat's presence), and the Android map draws at most 30 frames a second. The 2-min status stays: the site shows the user online only while asked.
- Location: one way to send it, `App.locate`, which says why nothing was sent. Always a fresh fix (rules at `deviceFixes`: a sure one at once, else the best after 4 s and a better one by GPS within 30 s, sent too; on coming to the front the first one is enough when it is good to 100 m and within 200 m of the last one sent, under a day ago): whenever the app comes to the front (unless one was sent under 60 s ago), when the phone's location is switched on, on Update now and My location, and before every pull in Members, Chats and Visits (waited for at most 8 s, then one search; a later one searches again). The Location page lists the last six attempts. Never in the background, never with display mode ghost or a fixed position. After a move Members waits for the distances from the new place: ranked by the old ones, the first page would stay in the old order.
- Caches (sizes explicit, Settings → Storage shows and clears them): Coil memory 15 % of heap, Coil disk 96 MB of the server's WebP bytes; video 128 MB LRU keyed by URL path (view-once uncached); MapLibre ambient tiles 64 MB; OkHttp disk cache 8 MB for header-cacheable session GETs only (media clients run without it, so nothing is stored twice). Chat DB: threads windowed (60 + 60 per page), messages of threads not opened for 30 days pruned at start.
- Image variants: card HTML carries one signed `medium.webp` (avatars) or `croped_thumb.webp` (photos); the signature is per variant, so lists use those and only the fullscreen viewer fetches `large.webp` (signed URLs from `version5/popins/user_galerie.php?uid=`).
- Cold start: with a stored uid and cookies the UI paints from cache at once (members first page from disk, chats from Room) and the session is checked behind it.
- Map: MapLibre `android-sdk-opengl` (the default artifact uses Vulkan); needs GLES 3.0, guarded. Avatars are loaded when the style asks for them (style-image-missing, zoom 11 and up), 8 parallel loads, 240-entry LRU; one `setGeoJson` per user list, built off main; a request covers 1.5× the view and pans inside it ask for nothing; the hidden map's view is GONE (surface released) and it gets onPause/onStop in the background.

## 7. Design

Based on the site's dark look, corrected for accessibility.

- **Themes.** Chosen in Settings, persisted, applied instantly: Light (plain), Light (colorful), Light (solarized), Dark (solarized), Dark (colorful), Dark (AMOLED), System. System = Light (colorful) / Dark (colorful), and Dark (AMOLED) instead when the panel looks like OLED (one heuristic: `Display.getHdrCapabilities().desiredMinLuminance` in (0, 0.01] nits; the emulator reports 0, so it falls back to Dark (colorful); the explicit choice covers misses). Each theme is one `Palette` data object in `:design` (background, three surface steps, border, text, secondary text, accent, status colours, chat bubbles, shadow size, media/scrim); composables read tokens only, never literal colours. Plain = neutral greys, minimal accent; colorful = the site's red `#C8102E` plus status colours; solarized = the standard Solarized palette; AMOLED = `#000000` background. Red is the accent (primary buttons, unread badges, selected icon), never a full-width bar; selected tab labels use the text colour. All text pairs meet 4.5:1, controls 3:1. System bar icons follow the theme.
- **Depth.** Two levels (`Level.Card`, `Overlay` → `Modifier.layer`): a soft shadow in light themes (half elevation below API 28), a hairline and the surface step. Dark themes have no shadow; AMOLED uses black surfaces with a `#303036` border.
- **Status.** Premium is a crown icon, certified a check badge; presence has a text label on the profile and in every content description (see Presence glyph).
- **Type.** System font (no bundled typeface; full script coverage for the 26 languages). All sizes in `sp`; layouts hold at 200% font scale.
- **Touch.** 48 dp minimum targets; icon buttons with content descriptions instead of text buttons wherever the icon says the same thing.
- **Density.** Compact, HIG-like: top bar ≥ 52 dp, 40 dp fields, 48 dp menu rows, 30 dp pills (48 dp to touch), grouped inset lists in Settings (sentence-case section headers, no leading icons, chevrons on rows that push, one left edge), menus as small anchored popups. One type scale (`TbnType`): rows and fields 16, names and control labels 15, notes and second lines 13, tags and times 12. Segments are as wide as their widest label and stack where they do not fit; no label is cut. Age is a tinted badge next to the name.
- **Materials.** Bars (`Modifier.bar`): opaque surface and a hairline; no blur, no grain. Motion: one curve (Motion.kt); pushed screens slide in, follow predictive back and block taps to the screen below; typing dots; `animateItem` in the thread only. "Effects" in Settings (and animator scale 0) turn motion off.
- **Errors.** One line: the site's message, "No connection", "Server error", "Signed out" or "Something went wrong"; Retry where a retry makes sense. Unsent chat messages stay with a clock, then "Not sent · Retry" or discard.
- **Presence glyph.** One everywhere (avatars, tiles, map dots): filled green = online, filled amber = active today, nothing on avatars for offline (grey dot only on the map, where the dot is the marker).
- **Map photos.** The same on both platforms (MapMarkers.kt, Map.swift): members that touch gather in a cluster with their number (28 to 46 dp), at every zoom; a tap zooms in, and members on one spot are listed. A single member is a 32 dp avatar in a 2.5 dp ring of the status, without a picture (and in discreet mode) a 12 dp dot. The own marker and, when the setting is on, favorites are never in a cluster.
- **Member cards.** Square grid or wide rows (toggle in the bar); landscape doubles the columns. Tapping expands inline to the full card with the photo strip, without `record_visit`; opening the profile is a separate action.
- **Shape and spacing (design/Tokens.kt).** Radius xs 4 (badges), sm 6 (chips, thumbnails), md 10 (cards, fields, groups, menus, bubbles with a 4 dp inner corner), lg 14 (dialogs, sheets, floating panels); Space 2/4/6/8/12/16/24; icons 16/20/24; rows 40 (compact) / 48 (with a control); one 1 dp hairline. Feature code uses the tokens.
- **Component family.** TbnDialog, TbnTextButton, Progress, TbnSheet, Toggle (36×22 drawn, 48 dp target) and TbnRangeSlider share surface level, hairline border and radius; features never call the Material versions directly.
- **Layering.** Background → cards (hairline + light shadow in light themes, surface step in dark, no shadow in AMOLED) → raised bars (top bar, nav bar, composer: opaque surface with grain and a hairline; pure black in AMOLED) → overlays (menus, dialogs, sheets, viewer).
- **States.** First load: one central Progress. Refresh: pull indicator. Paging: `Pager` in :design (uid list once, cards in batches). Empty: one muted line. Error: ErrorState (line + Retry) for a first load, and as the last grid item for a further page; a failed refresh is a red notice under the header, tapped to try again. The refresh spinner shows for a refresh only (`Pager.refreshing`).
- **Contrast.** All palettes meet 4.5:1 for text and 3:1 for icons/status colours; the site's daltonien setting switches presence colours to blue/orange.
- **Wide screens.** Pushed screens and Settings cap at 720 dp; grids use adaptive columns (tiles ≈116 dp, rows ≥340 dp, video tiles ≈110 dp).
- **Haptics.** Long-press menus and send; the toggle ticks. System haptic settings apply.
- **Chat.** Dense: tight bubbles, consecutive messages from one sender within 5 min grouped with 1 dp gaps and a squared inner corner, no gutters. Exact time on every message (HH:mm, following the device 12/24 h setting, inline after the text); long-press shows full date and time plus read state. Day separators (Today, Yesterday, weekday + date). Own messages show ✓ sent / ✓✓ read. Typing indicator in the header and as a row in the thread. Unsent text is kept per chat until sent or signed out (`drafts`, in memory).
- **Map.** Site style per theme (`map_light3` / `map_dark3`, JSON fetched once a day). Markers as under Map photos; own marker in the accent; locate-me button. Tap a cluster to zoom in, a dot or avatar for the member card. Min zoom 5. Offline: the cached style even if older than a day; the center is asked again on every start until it arrives. No location set: France, with "No location yet", or how to set a fixed one.
- **Structure.** Bottom bar: Members, Map, Chats, Videos, Settings; each tab keeps its state, the map stays alive hidden. Unread counts as badges. Member lists in grid or compact rows (the site's two modes).
- **Status and location.** Settings shows Available now, Invisible and Discreet mode as switch rows (one accessibility node each) mirroring the server state; a visit starts from the last known states and reads them behind. Location: device (off by default) or fixed by long-pressing the map; shown to others as precise, approximate or hidden.
- **Notifications.** Background sync via WorkManager every 15 min plus a burst (2/4/8 min) after leaving the app; first run only stores a baseline; while the app is in front its own toasts tell the news (not of what is in view), and notifications join the shade silently only with "Notify while open". Chats use MessagingStyle with avatar, conversation shortcut, inline Reply and Mark read; visits are one summary notification. From Android 11 a chat, flashes included, can float as a bubble (its button on the notification, or Open as bubble in the chat); the icon is the name's first character over the discreet picture. A read chat keeps its bubble: the notification is hidden, not cancelled. No bubbles in discreet mode or on low-memory phones; everything else is then as without them. Optional "Live messages" keeps the socket in a foreground service.
- **Privacy.** Discreet mode is the site's setting; every picture is then the same soft blur (`peopleImage`), full screen too, never the site's own pixelated file (view-once media apart). Biometric lock and hide from recents are not built.
- **Screen readers.** Every image-only control has a label; cards read as one item ("name, age, city, online").

**Rules (one per element, every screen):**
- Trailing affordances: a chevron when the row opens a page, the external icon when it leaves the app, a toggle for on/off (the whole row is the switch), a value in secondary text before the chevron. All of them end on the row's 14 dp inset.
- Destructive colour (`error`) only for delete, discard and block, in menus and in the dialog's action. Sign out, report and remove-from-list are plain. Delete account sits alone in the last group.
- Dialog: title; optional body 8 dp below; buttons at the end, Cancel (secondary) then the action (SemiBold, `text` or `error`). Without a body the buttons sit 12 dp under the title.
- Notice (under the top bar) for results: a success line clears after 3 s, an error line is red and stays until tapped or the next success (`LocalNotifyError` for those of menus and cards, which also go with the page they happened on). ErrorState with Retry only when the screen has nothing else to show.
- Loading: one central Progress for a first load, the 2 dp line under the top bar while an action runs. Empty: one muted line, "No …".
- Section headers: sentence case, label size, secondary colour, on the 14 dp inset.
- List rows: 48 dp minimum, 14 dp side inset, dividers inset 14 dp. Menu rows 48 dp, fields 40 dp.
- Icons: `IconSize.xs` 14 inline with text, `sm` 16 in rows and menus, `md` 20 in tiles and filters, `lg` 22 in buttons and the nav bar.
- Radii (`Radius`): xs badges and the joined corners of bubbles, sm chips and thumbnails, md cards, fields, groups, menus and tiles (`CardShape`), lg dialogs, sheets and panels (`PanelShape`), `bubble` 20 dp chat bubbles.
- Bubble material (fill, top sheen, rim brighter at the top, 1 dp shadow in light themes): chat bubbles, pending bubbles, the typing bubble and reaction pills. Nothing else uses it; cards and panels use `layer`.
- Sliders: one `TbnSlider` (3 dp track, 14 dp ring thumbs, one or two values, per-thumb progress semantics and arrow keys) for seeking and ranges; no Material sliders.
- Pushed screens hide the nav bar and get their own bottom inset; the screen underneath keeps its padding and scroll.
- Selected state everywhere: accent-soft fill with an accent hairline (pills, segments, nav pill); Members modes are pills like the video filters. Member tiles are rounded cards with 4 dp gaps and press feedback; map clusters use the accent.
- Save to gallery: the viewer (photos and videos of profiles, chats and albums), the video player and the chat bubble menu (photos, videos, voice messages) save into Pictures, Movies or Music/TB through the media client; Android 9 and older ask for storage access first.
- Dialogs that hold typed or recorded content (`modal`: recorder, testimonial, report, PIN) ignore a tap beside them.
- Dates and times are in English, as every other word (`Time.kt`).
- Sheets and dialogs take the initial focus on their frame (`holdFocus`), so no window opens the keyboard by itself.
- What a screen shows in its first frame is what it keeps showing: what is in memory, a view model, Room or prefs is there from the start (switches, places, distances, a chat's header, a video's thumbnail). What comes later fills a place kept for it and moves nothing.
- ErrorState retries once by itself on the offline → online edge (`LocalOnline` from the app's network callback); never on first show.
- `buildToolsVersion` is pinned to 37.0.0 (the AGP default, 36.0.0, is not installed here).

## Glossary (UI text)

Taken from the site's English pages. Sentence case, no trailing full stops, no emoji.
Favorites, Add to favorites / Remove from favorites, testimonials, Blocklist, Visits, Discreet mode, Invisible, Delete chat, Sign in / Sign out, location (never "position"), Voice message, email, Media, Quick replies. Presence: Online, Active today, Offline. Errors: the site's message, "No connection", "Server error", "Signed out", "Something went wrong". Smileys (the site's [e:1]–[e:10]): the site's figures in bubbles, quotes and chat previews; one emoji where only text fits (notifications, descriptions, the press-and-hold preview), by decision. Theme names: Light (plain), Light (colorful), Light (solarized), Dark (solarized), Dark (colorful), Dark (AMOLED), System.

## 8. Risks

1. **Cloudflare** may treat OkHttp differently from a browser despite the UA. Answered in step A2.
2. **HTML cards** can change without notice. All parsing is in `:site`, so a change is a one-file fix, but it is recurring maintenance.
3. **No native push.** The site uses Firebase web push, which a third-party app cannot register for; background delivery is the 15-minute sync or the always-connected mode.

## 9. Identity, version, login matching

- Application id `dev.Scharkenberg.TB` (the Kotlin namespace stays `tbn.*`), label "TwoBalloons" (the site never sees it: requests carry the Edge user agent), versionName 0.5.6, versionCode 506 (written 000506). Settings shows the version in its footer.
- Icons: one family of vector drawables built from the site's favicon colours (white on `#B70300`) and the name, with two balloons as the motif ("Two Balloons"). It covers the adaptive launcher icon (foreground, background, monochrome), the round badge for API 24–25 (`icon` and `roundIcon`), the notification small icon, and the Quick Settings tile. Conversation shortcuts fall back to the launcher icon.
- Times are 24-hour HH:mm everywhere (bubbles, list, menus, accessibility text, notification sub-text); dates keep the locale format.
- Site domains (checked 2026-12-14 with read-only GETs). There is one account base on `www.theblowers.com`:
  - `theblowers.com` redirects to `www.theblowers.com`.
  - `www.lespompeurs.com`, `lespompeurs.com` and `www.lespompeurs.fr` redirect to `www.theblowers.com/fr/`; the site's assets still live under `custom/lespompeurs/`.
  - The language versions are paths, not domains: hreflang links cover fr, en, es, pt, br, de, it, tr, nl, zh, tw, ja, ko, vi, ru, pl, uk, hi, ar, ro, cs, bg, hu, hr, da and el, each as `www.theblowers.com/<lang>/`.
  - So a browser-saved login sits under `www.theblowers.com`, or under `lespompeurs.com` for old French saves.
- Password managers, what the app does: both login fields are platform EditTexts with autofill hints (username + emailAddress, password) and `importantForAutofill=yes`, in one window. Each field reports the web domain `www.theblowers.com` in its autofill structure. A successful login calls `AutofillManager.commit()`, which ends the session and triggers the save prompt. The manifest carries the app half of the Digital Asset Links statement (`asset_statements` → the site's assetlinks.json).
- Password managers, the limit: `https://www.theblowers.com/.well-known/assetlinks.json` exists but is an empty list (`[]`). Automatic, verified app↔site sharing needs the site's operator to publish a statement for `dev.Scharkenberg.TB` with the signing certificate's SHA-256. Until then, matching relies on each manager: those that honour the web domain in the autofill structure offer the site's login directly; others need the user to link the app to the site entry once. The autofill framework exists from API 26; API 24–25 has none.
- **MP3 encoder.** `third_party/lame` holds LAME 3.100's `libmp3lame` sources, unmodified: the upstream tarball (SHA-256 `ddfe36ca…b1da1e`, fetched from Debian's archive because SourceForge serves HTML to browser user agents), plus `COPYING`. `:feature:chat` builds them with `src/main/cpp/CMakeLists.txt` into one shared library, `libtbmp3.so`. The build has no autoconf (a few `-D` defines instead), only the JNI symbols are visible, and unused code and the debug info are dropped at link time (AGP strips with the app's own NDK version, which is not installed here). `mp3.c` bridges through direct ByteBuffers. `Mp3Recorder` reads PCM16 mono at 44.1 kHz from AudioRecord in 100 ms blocks on one audio-priority thread and writes MP3 frames as they come; it holds no WAV and stops itself at 5 minutes.
  - Build needs NDK 30.0.16248370 and CMake 3.31.6. The SDK under Program Files is read-only, so CMake sits in `%LOCALAPPDATA%\Android\tbn-sdk` and `local.properties` points to it with `cmake.dir`.
  - LGPL: the library is linked dynamically. The licence text ships as `assets/licenses/LAME-COPYING.txt`, and the Settings footer names LAME with a link to its source.

## Numbers (first measured → now)

Emulators: API 36 x86_64 (pixel_10a, release build unless noted) and API 24 x86_64.

| Measure | First | Now | Note |
|---|---|---|---|
| Cold start, release, API 36 | 422–785 ms | 505–547 ms (round 4, quiet host) | Round 6 re-measure not usable: host CPU at 90 %, the system Settings app itself took 2.3–17 s |
| Cold start, debug, API 24 | 1919 ms | not re-measured | same host load |
| Idle API requests per minute | 9, then 8 (earlier rounds) | 0 on Chats, Videos and Settings; Members 1.5 (status of the shown members, 3 every 2 min); Map 1 (the shown area each minute) | socket events otherwise; one `update_status` when an event asks for it; images and tiles excluded |
| Idle frames in 30 s, per tab | – | 0 on all five tabs | gfxinfo, release |
| PSS after the 300-member scroll | – | 140 MB, 95 MB after trim | round 3, not re-measured |
| Janky frames, members fling | 25.6 % | 19.4 % | the emulator's own Settings app: 32.3 % |
| Janky frames, chats fling | 13.4 % | 4.9 % | thread ≈ 13 % |
| APK per ABI (arm64 / armv7 / x86_64) | 6.73 / 6.18 / 6.79 MB | 6.59 / 6.06 / 6.61 MB | R8, compressed native libs |
| Kotlin lines (all modules) | 6568 (start of round 1) | 7304 | rounds 1–6 added parity, reliability and the design system |

## Needs owner

An ordered checklist. Steps 1–12 and 17–29 are write paths built from the site's own JavaScript and never executed on the owner's account; do them with a second, throwaway account as the other side (B), watching the result in Edge on both accounts. Each step names what to check.

1. **Chat text** to B, then a reply from B: bubble pending → sent → read ticks, B sees it live, incoming arrives without polling. Delete one message on both sides.
2. **Typing and read receipts**: type while B watches; B reads; ticks turn double.
3. **Photo from the private album, then from the device** (chunked upload), each once normal and once view-once: B can open the view-once item once; "Viewed" appears on the sender's side.
4. **Video upload to chat** right after uploading: does the site accept it before processing ends?
5. **Flash** B with each of the four texts: one-time tako/toka accepted; B sees the flash as a chat message.
6. **Favorite** B from the profile and from the thread menu; remove again. The thread menu label follows the state.
7. **Testimonial** on B (after chatting), **rate and comment** one of B's videos.
8. **Block** B, check B disappears and cannot write; **unblock** from Settings → Blocklist.
9. **Report** B with type "other" and a test message (consider telling the site's team first).
10. **Delete chat** with B: list entry gone, history gone on reopen.
11. **Profile save** (presentation), **password change** on the throwaway account only, **site settings** save (sound), **Available now** and **Invisible** toggles, **location display** precise/approximate/ghost, **fixed position** by long-press.
12. **Album actions**: set profile photo, move public ↔ private, remove.
13. **Notifications**: with the app closed, B writes; MessagingStyle notification, inline Reply, Mark read; a visit by B produces the visits summary.
14. **Live messages** for an hour with the screen off: messages arrive; battery use acceptable.
15. **Background polling with inactif=1**: on a visible account, confirm "last seen" does not move while the app only syncs in the background.
16. **Delete account** on the throwaway account only (typing DELETE required).

17. **Reactions**: react to one of B's messages with each kind; take one back (react id 0); B sees them live (`chat_new_react`).
18. **Translate** a message of B's (premium; non-premium gets `premium_needed`).
19. **Predefined messages**: find out why `getPredefMessages` answers `connection_needed` with `error_fields: uid` (premium-only? another parameter?). Then pick one and check the text lands in the input only (`usePredefMessage` was never called).
20. **Send position** to B; B's web chat shows the map card.
21. **Audio message** to B (MP3 from the bundled LAME): the upload is accepted, B can play it on the web, and its length and quality are right.
22. **Report a video** of B's (`more[video_uid]`), type "autre", test text.
23. **Rotate** a public and a private album photo.
24. **Show or hide age** (premium) twice; the site message appears.
25. **Discreet mode** on, then off: photos blur at once; off, every page (open or not) shows plain photos within seconds, without a refresh. Received photos to view once are censored files always.
26. **Delete a testimonial**: one B wrote on A, and one A wrote on B (if the site shows the control there).
27. **Share link** from the own profile (`get_share_link`); the link opens the profile.
28. **Position on the map** of B (`user_position` popin): visible, approximate and hidden settings on B's side. Only the own position was read.
29. **Flash received**: B flashes A with each of the four texts (ids 1, 2, 7, 5); A's chat shows a flash bubble, the list shows the bolt, and the notification starts with "⚡ Flash".

Decisions:
- Expiring media: the web has no timer options (view once only). Keep it that way?
- Privacy extras (discreet mode, biometric lock, hide from recents): build them?

## Parity inventory (website → app)

Legend: ✓ done · ✗ missing · – deliberately out (backlog)

| Page | Feature / action | App |
|---|---|---|
| Members | Suggested / Online / New / All modes | ✓ |
| Members | Favorites mode (favorites list ids, filter to/from) | ✓ (heart tab, My favorites / Favorited me; Settings → Favorites opens it) |
| Members | City, age, looking-for, mobility, keyword, username | ✓ |
| Members | Mosaic / compact / list display | ✓ (grid / rows) |
| Members | "NOW" (available now), "NEW" badges on cards; boosted members first, boosted and moderators marked | ✓ |
| Members | Card actions: message, favourite, flash, map position, report, block | ✓ message on card · others on the profile |
| Profile | Photo gallery, fullscreen with zoom and swipe | ✓ (round 2) |
| Profile | Play profile videos | ✓ (round 2) |
| Profile | Favourite toggle | ✓ |
| Profile | Flash (4 predefined texts, `api/chat/send_flash`) | ✓ implemented, not executed |
| Profile | Report (`send_alert`: type, message, stolen-photo owner) | ✓ implemented, not executed |
| Profile | Block (`send_block`, `to_user_uid`, `length=12`) | ✓ implemented, not executed |
| Profile | Show position on map (`user_position` popin) | ✓ (opens the Map tab there) |
| Profile | Testimonials: read, more, write | ✓ |
| Profile | Share link (`get_share_link`) | ✓ (own profile, share sheet) |
| Chat list | Conversations, unread, ticks, search | ✓ |
| Chat list | Archive (= "Delete chat") | ✓ |
| Chat list | Unread-only filter | ✓ (round 2) |
| Thread | Text, reply/quote, delete, copy | ✓ |
| Thread | Photos/videos from album or device, view once | ✓ |
| Thread | Audio messages: play | ✓ (round 2) |
| Thread | Audio messages: record (`api/chat/recordAudioMessage`) | ✓ (real MP3: AudioRecord → LAME, 44.1 kHz mono 64 kbit/s CBR) |
| Thread | Reactions (`chat_sendReact`, ids 1–8) | ✓ |
| Thread | Translate (`translate`) | ✓ (premium on the site) |
| Thread | Predefined messages (`getPredefMessages`, `usePredefMessage`) | built; the site refuses the list for this account (`connection_needed` with `error_fields: uid` for every uid tried), so the picker says so |
| Thread | Send position (`api/chat/send_position`) | ✓ (last known device position) |
| Thread | Photos/videos exchanged | ✓ (from the loaded conversation) |
| Thread | Menu: report, block, add to favourites, delete chat | ✓ (round 2; writes not executed) |
| Thread | Typing, read receipts, presence | ✓ |
| Thread | Webcam | ✓ requests as messages; the site has no call any more |
| Map | Clusters, members, info card, fixed position | ✓ |
| Map | Own marker, locate me | ✓ (round 2) |
| Map | Ghost / display mode | ✓ (Settings → Location) |
| Videos | List, search, order, visited filter, rate + comment | ✓ |
| Videos | Player controls: pause, seek, position, fullscreen | ✓ (round 2) |
| Videos | Views / date / grades line | ✓ |
| Videos | Report video (`send_alert` with `more[video_uid]`) | ✓ |
| Videos | The uploader's other videos (search by uploader name) | ✓ (on demand) |
| Profile | Delete testimonial (`remove_comment`, where the card has `.delete_comment_card`) | ✓ |
| Thread | Flash messages (`type: flash`, list card `.m_type_flash`) | ✓ (flash bubble, list icon, notification) |
| Videos | Watch time (`api/videos/record_time`: `action=user_video_record_time, uid, time` in seconds) | ✓ (only with Settings → Show my visits; every 10 s while the video page really plays, and at the end; demo only so far) |
| Videos | View call (`user_video_add_visit`) | – (the site's page never sends it: its timer names `video_add_visit`, the function is `user_video_add_visit`) |
| Visits | List, remove, mark read | ✓ |
| Favorites / blocklist | Mine, of me (Members), unblock (Settings) | ✓ |
| Albums | Upload, public/private, profile photo, remove | ✓ |
| Albums | Rotate (`user_rotate_photo`, `privatePhotos_rotate`) | ✓ |
| Edit profile | All form fields incl. e-mail | ✓ |
| Edit profile | Password change (`new_abango`, `new_abango_confirm`) | ✓ (round 2) |
| Edit profile | Hide age (`switch_hideAge`, premium) | ✓ (Settings → Show my age) |
| Settings | All `reglages` selects | ✓ |
| Settings | Available now, invisible, discreet mode (`setDiscretMode`) | ✓ |
| Settings | Export data (`en/export-datas`) | ✓ (opens in browser) |
| Settings | Delete account | ✓ screen, not submitted |
| Counters | Chat, visits | ✓ |
| Counters | Testimonials, video comments, flashes (socket `comment_sent`, `video_comment_sent`, `flash_sent`) | ✓ (round 2) |
| Account | Premium purchase, boost, sign-up, Google/Apple sign-in | – |
