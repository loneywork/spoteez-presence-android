# SpoTEEZ Presence for Android

**English** · [Русский](#русский)

Shows what you listen to, watch and play on your phone in [@SpoTEEZbot](https://t.me/SpoTEEZbot), so your Telegram
chats see it. The computer version lives in [spoteez-presence](https://github.com/loneywork/spoteez-presence).

## Download

[**Latest release**](https://github.com/loneywork/spoteez-presence-android/releases/latest) — `SpoTEEZ-Presence-<version>.apk`, Android 8.0 or newer.

1. Install the APK; Android asks to allow installing from your browser or file manager.
2. Press **Connect with Telegram** and confirm the phone in the bot. A subscription to
   [@spoteezy](https://t.me/spoteezy) is required.
3. Allow notification access. An app installed from a file is refused at first: the app shows how to lift that.
4. To show games, turn **Show games** on and allow usage access.

Full guide (in Russian): <https://spoteez.cc/docs/android>.

The app looks for a new release on GitHub once a day and when opened, and offers to download it. It can be turned off
in the settings.

## What is sent

- From players you choose: title, artist, album, a cover link, the track's length and position, the app or (in a
  browser) the known site.
- From games, if turned on: the package and name of the open game.
- Nothing else. Notification access is how Android exposes media sessions; the text of your notifications is not
  read, apart from the site name in a browser's player notification.

## Build

JDK 21 and Android SDK 37.

```sh
./gradlew testDebugUnitTest assembleDebug
```

`-PapiUrl=http://127.0.0.1:8099` points a test build at `tools/mock_server.py`. A release build is signed when
`keystore.properties` (`storeFile`, `storePassword`, `keyAlias`) is present.

## Русский

Показывает в [@SpoTEEZbot](https://t.me/SpoTEEZbot), что вы слушаете, смотрите и во что играете на телефоне.

[**Скачать последнюю версию**](https://github.com/loneywork/spoteez-presence-android/releases/latest) (Android 8.0 и новее).
Установка, разрешения и что отправляется: <https://spoteez.cc/docs/android>.

## License

[MIT](LICENSE)
