# MusicOff

Приложение для Android TV / Google TV и телефонов (Android 9+). Слушает общий звук устройства, находит музыку и
в реальном времени заглушает или вырезает её. Речь, природа и другие звуки остаются.

An app for Android TV / Google TV and phones (Android 9+). It listens to the overall sound of the device, finds music
and mutes or removes it in real time. Speech, nature and other sounds stay.

Всё работает на самом устройстве: разрешения на доступ в интернет нет, звук не записывается и никуда не отправляется.

Everything runs on the device itself: the app has no internet permission, and sound is never recorded or sent anywhere.

Языки приложения: English (по умолчанию), Русский, Türkçe, العربية.

App languages: English (default), Русский, Türkçe, العربية.

## Установка на ТВ / Installing on a TV

1. Скачайте APK со страницы [Releases](https://github.com/AsSabr/MusicOff/releases).

   Download the APK from the [Releases](https://github.com/AsSabr/MusicOff/releases) page.

2. На ТВ: Настройки → Система → Об устройстве → 7 раз нажать «Сборка». Появится «Для разработчиков», там включите
   «Отладка по USB» или «Беспроводная отладка».

   On the TV: Settings → System → About → press the build number 7 times. “Developer options” will appear; turn on
   “USB debugging” or “Wireless debugging” there.

3. На компьютере в той же сети выполните команды ниже. Адрес ТВ виден в его настройках сети, `adb` входит в Android
   SDK Platform-Tools.

   On a computer in the same network, run the commands below. The TV address is shown in its network settings; `adb` is
   part of Android SDK Platform-Tools.

   ```
   adb connect TV_ADDRESS
   adb install -r MusicOff-1.2.apk
   ```

   Если ТВ просит код сопряжения, сначала выполните `adb pair ADDRESS:PORT CODE`. Без компьютера: скопируйте APK на
   флешку и откройте его файловым менеджером на ТВ.

   If the TV asks for a pairing code, run `adb pair ADDRESS:PORT CODE` first. Without a computer: copy the APK to a USB
   drive and open it with a file manager on the TV.

4. Откройте MusicOff, выберите язык в строке Language, нажмите «Включить» и разрешите запись звука. Микрофон не
   используется: Android требует это разрешение, чтобы слушать звук самого устройства.

   Open MusicOff, choose the language in the Language row, press “Turn on” and allow audio recording. The microphone is
   not used: Android requires this permission to listen to the sound of the device itself.

5. Для автозапуска, значка, подписи и окна отладки дайте «Доступ: поверх других приложений».

   For autostart, the icon, on-screen messages and the debug window, grant “Access: display over other apps”.

6. Чтобы не трогать звук в выбранных приложениях, дайте «Доступ: статистика использования».

   To leave the sound of chosen apps alone, grant “Access: usage statistics”.

### Режим вырезания / Removing music under speech

Экспериментальный режим для Android 10+: музыка вырезается из-под речи. Один раз выполните на компьютере команды ниже,
потом выберите в приложении «Режим» → «Вырезать музыку из-под речи».

An experimental mode for Android 10+: music is removed from under speech. Run the commands below once on a computer, then
choose “Mode” → “Remove music under speech” in the app.

```
adb shell pm grant tv.nomusic android.permission.DUMP
adb shell appops set tv.nomusic PROJECT_MEDIA allow
```

Вторая команда убирает запрос согласия на захват звука при каждом включении ТВ.

The second command removes the sound capture prompt that would otherwise appear every time the TV is turned on.

## Что видно на экране / What you see on the screen

- **Значок в правом верхнем углу**: приложение работает. Выключить его можно в самом приложении, первой строкой.

  **Icon in the top right corner**: the app is running. To turn it off, open the app and use the first row.

- **Подпись рядом со значком**: музыка сейчас заглушена, приглушена или вырезается.

  **Message next to the icon**: music is being muted, lowered or removed right now.

- **Окно отладки слева вверху**: что приложение слышит, что решило, как быстро, и подсказка (⚠), если что-то не так.

  **Debug window in the top left corner**: what the app hears, what it decided, how fast, and a hint (⚠) if something
  is wrong.

Каждое отключается отдельной строкой в настройках.

Each of them can be turned off with its own row in the settings.

## Известные ограничения / Known limitations

- Музыка заглушается примерно через секунду: столько звука нужно модели. Голос возвращается быстрее, обычно за
  0,1–0,2 с (замер на эмуляторе). Если голос намного тише музыки, приложение может его не заметить.

  Music is muted after about a second: the model needs that much sound. The voice comes back faster, usually within
  0.1–0.2 s (measured on an emulator). If the voice is much quieter than the music, the app may miss it.

- Быстрый возврат голоса может принять пение за речь и на секунду пропустить песню. Если это мешает, выберите
  «Возврат голоса» → «Осторожно».

  The fast voice return can mistake singing for speech and let a song through for a second. If this bothers you, choose
  “How the voice comes back” → “Careful”.

- Звук, который ТВ отдаёт на ресивер или саундбар в Dolby/DTS, не проходит через Android. Выберите в настройках звука
  ТВ формат PCM или «Стерео».

  Sound that the TV sends to a receiver or soundbar as Dolby/DTS does not pass through Android. Choose PCM or Stereo in
  the TV sound settings.

- Под речью вырезание ослабляет музыку примерно на 8 дБ, а не убирает совсем, и добавляет около 0,3 с задержки звука.

  Under speech, removal makes music about 8 dB quieter rather than removing it completely, and delays the sound by about
  0.3 s.

- В приложениях, запретивших захват звука, музыку вырезать нельзя: она заглушается.

  In apps that forbid sound capture, music cannot be removed: it is muted instead.

## Как устроено / How it works

| Часть / Part | Файл / File | Что делает / What it does |
|---|---|---|
| Прослушивание<br>Listening | `VisualizerSource.kt` | Берёт общий звук через `Visualizer` (сессия 0) и склеивает снимки в поток<br>Takes the overall sound from `Visualizer` (session 0) and stitches the snapshots into a stream |
| Распознавание<br>Recognition | `Classifier.kt`, `Detector.kt` | Модель YAMNet, 5 проверок в секунду, а пока звучит музыка, 10<br>YAMNet model, 5 checks per second, 10 while music is playing |
| Быстрый голос<br>Fast voice | `VoiceSpotter.kt` | Всё время слушает голос моделью GTCRN и, если под музыку заговорили, сразу возвращает звук<br>Listens for a voice all the time with the GTCRN model and brings the sound back at once when someone speaks over music |
| Выделение голоса<br>Voice extraction | `Gtcrn.kt`, `Separator.kt` | Модель GTCRN, посчитанная напрямую на Kotlin: в 8 раз быстрее универсального движка<br>GTCRN model computed directly in Kotlin: 8 times faster than a general-purpose engine |
| Решение<br>Decision | `Decider.kt` | Музыка, речь под музыку или музыки нет; проверяет быстрый голос<br>Music, speech over music or no music; double-checks the fast voice |
| Заглушение<br>Muting | `Muter.kt` | `DynamicsProcessing` на сессии 0; запасной вариант: громкость<br>`DynamicsProcessing` on session 0; the fallback is the volume |
| Вырезание<br>Removal | `CutEngine.kt`, `Sessions.kt` | Захват звука, модель GTCRN, проигрывание только голоса<br>Sound capture, GTCRN model, playing back only the voice |
| Служба и экраны<br>Service and screens | `GuardService.kt`, `MainActivity.kt`, `AppsActivity.kt` | Работа в фоне, настройки, список приложений<br>Background work, settings, list of apps |
| Поверх приложений<br>Over other apps | `Overlay.kt`, `Diagnostics.kt` | Значок в углу, подпись, окно отладки<br>Corner icon, message, debug window |
| Языки<br>Languages | `Lang.kt`, `res/values*` | Язык выбирается в приложении, по умолчанию английский<br>The language is chosen in the app, English by default |

`Visualizer` стоит в цепочке эффектов раньше `DynamicsProcessing`, поэтому приложение слышит музыку и тогда, когда она
заглушена.

`Visualizer` comes before `DynamicsProcessing` in the effect chain, so the app hears the music even while it is muted.

## Сборка / Building

Нужны JDK 17, Gradle 8.11.1 и Android SDK 35.

You need JDK 17, Gradle 8.11.1 and Android SDK 35.

```
gradle :app:testDebugUnitTest :app:assembleRelease
```

`NOMUSIC_BUILD_DIR` задаёт короткую папку сборки, если путь к проекту слишком длинный для Windows.

`NOMUSIC_BUILD_DIR` sets a short build folder if the project path is too long for Windows.

Подпись берётся из `keystore/keystore.properties`, в репозитории этой папки нет. Сохраните свою папку `keystore`: без
неё нельзя выпустить обновление, которое встанет поверх установленной версии.

The signature is taken from `keystore/keystore.properties`; this folder is not in the repository. Keep your own
`keystore` folder safe: without it you cannot release an update that installs over the existing version.

`testplayer` — вспомогательный проигрыватель для проверки на эмуляторе, в APK он не входит. Сценарии проверки описаны
в [tools/README.md](tools/README.md).

`testplayer` is a helper player for testing on an emulator; it is not part of the APK. The test scenarios are described
in [tools/README.md](tools/README.md) (in Russian).

## Модели / Models

- YAMNet, Google, Apache License 2.0
- GTCRN, Rong Xiaobin, MIT ([LICENSE-gtcrn.txt](app/src/main/assets/LICENSE-gtcrn.txt))

  Веса для `Gtcrn.kt` лежат в `gtcrn.bin`. Их готовит `tools/gtcrn.js` из файла `gtcrn_simple.onnx` авторов модели.

  The weights for `Gtcrn.kt` are in `gtcrn.bin`. `tools/gtcrn.js` makes them from the model authors' `gtcrn_simple.onnx`.
