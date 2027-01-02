# MusicOff

Приложение для Android TV / Google TV и телефонов (Android 9+). Слушает общий звук устройства, находит музыку и
в реальном времени заглушает или вырезает её. Речь остаётся, а в режиме «Вырезать» остаются и другие звуки под музыку.

An app for Android TV / Google TV and phones (Android 9+). It listens to the overall sound of the device, finds music
and mutes or removes it in real time. Speech stays, and in the “Remove” mode so do other sounds heard over the music.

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

3. На компьютере в той же сети выполните команды ниже. Вместо `TV_ADDRESS` подставьте адрес ТВ из его настроек сети,
   вместо `FILE.apk` скачанный файл. `adb` входит в Android SDK Platform-Tools.

   On a computer in the same network, run the commands below. Replace `TV_ADDRESS` with the TV address from its network
   settings and `FILE.apk` with the downloaded file. `adb` is part of Android SDK Platform-Tools.

   ```
   adb connect TV_ADDRESS
   adb install -r -g FILE.apk
   ```

   Ключ `-g` сразу даёт приложению все нужные доступы, и они не пропадают при отключении питания.

   The `-g` key gives the app all the access it needs right away, and it is not lost when the power is cut.

   Если ТВ просит код сопряжения, сначала выполните `adb pair ADDRESS:PORT CODE`. Без компьютера: скопируйте APK на
   флешку и откройте его файловым менеджером на ТВ.

   If the TV asks for a pairing code, run `adb pair ADDRESS:PORT CODE` first. Without a computer: copy the APK to a USB
   drive and open it with a file manager on the TV.

4. Откройте MusicOff, выберите язык в строке Language и нажмите «Включить». Если появится запрос, разрешите запись
   звука. Микрофон не используется: Android требует это разрешение, чтобы слушать звук самого устройства.

   Open MusicOff, choose the language in the Language row and press “Turn on”. If asked, allow audio recording. The
   microphone is not used: Android requires this permission to listen to the sound of the device itself.

5. Если ставили без `-g`, дайте два доступа внизу главного экрана:

   If you installed it without `-g`, grant two kinds of access at the bottom of the main screen:

   - «Поверх приложений»: для автозапуска, значка, подписи и вопроса о новом приложении.

     “Show over apps”: for autostart, the icon, on-screen messages and the question about a new app.

   - «Доступ к статистике»: чтобы музыка убиралась только в выбранных приложениях.

     “App usage access”: to remove music only in the chosen apps.

   После этого перезагрузите устройство через его настройки. Android 14 сохраняет выданный доступ не сразу, а примерно
   через полчаса: если раньше выключить устройство из розетки, доступ пропадёт.

   Then restart the device from its settings. Android 14 does not save the access right away but after about half an
   hour: if the device is unplugged before that, the access is lost.

6. Телевизоры TCL не дают сторонним приложениям запускаться при включении. Для них в MusicOff есть обход: после
   установки один раз откройте приложение и проверьте, что оно включено. После включения ТВ оно запускается само в
   течение двух минут. Если автозапуск всё равно не работает, разрешите его в программе Safety Guard (Permission Shield
   → Auto Launch Permission: Auto Manager выключить, MusicOff включить). Если такого пункта нет, выполните на
   компьютере команды ниже. Из первых двух одна ответит ошибкой, это нормально: название зависит от прошивки. Третья
   сохраняет разрешение, без неё оно может пропасть при выключении.

   TCL TVs do not let third-party apps start when the TV turns on. MusicOff has a workaround for them: open the app
   once after installing it and check that it is turned on. It then starts by itself within two minutes after the TV
   turns on. If autostart still does not work, allow it in the Safety Guard app (Permission Shield → Auto Launch
   Permission: turn Auto Manager off, turn MusicOff on). If there is no such item, run the commands below on a
   computer. One of the first two will report an error, which is fine: the name depends on the firmware. The third one
   saves the permission, which may otherwise be lost when the TV is turned off.

   ```
   adb shell appops set tv.nomusic AUTO_START allow
   adb shell appops set tv.nomusic APP_AUTO_START allow
   adb shell appops write-settings
   ```

### Приложения / Apps

Музыка убирается только в выбранных приложениях. При первом запуске MusicOff сам выбирает установленные приложения для
видео и музыки: YouTube, онлайн-кинотеатры, плееры, ТВ-каналы, браузеры, трансляцию с телефона. В остальных звук не
меняется. О новом таком приложении MusicOff спросит, когда вы его откроете. Если он его не узнал, включите сами:
«Приложения» → «Показать все».

Music is removed only in the chosen apps. On the first start MusicOff itself chooses the installed video and music apps:
YouTube, streaming services, players, TV channels, browsers, casting from a phone. The sound of other apps is left alone.
MusicOff will ask about a new app of this kind when you open it. If it does not recognize one, turn it on yourself:
“Apps” → “Show all”.

### Режимы / Modes

- **Заглушать** (по умолчанию): пока играет музыка, весь звук молчит, а когда начинают говорить, возвращается.
  Подходит любому устройству и ничего не требует. Пока говорят под музыку, звук немного другой: бас и тарелки убраны.
  Это меняет строка «Речь под музыку».

  **Mute** (default): while music plays, all sound is silent, and it comes back when someone starts talking. Works on any
  device and needs nothing else. While people talk over music, the sound is slightly different: bass and cymbals are cut.
  The “Speech over music” row changes this.

- **Вырезать** (Android 10+, экспериментальный): убирается только музыка, а речь, удары, шаги, животные и другие звуки
  остаются. Нужен компьютер один раз и достаточно быстрое устройство.

  **Remove** (Android 10+, experimental): only the music is removed, while speech, impacts, steps, animals and other
  sounds stay. Needs a computer once and a fast enough device.

Для режима «Вырезать» один раз выполните на компьютере команды ниже, потом выберите в приложении «Режим» → «Вырезать».

For the “Remove” mode, run the commands below once on a computer, then choose “Mode” → “Remove” in the app.

```
adb shell pm grant tv.nomusic android.permission.DUMP
adb shell appops set tv.nomusic PROJECT_MEDIA allow
adb shell appops write-settings
```

Первая команда не нужна, если ставили с `-g`. Вторая убирает запрос согласия на захват звука при каждом включении
устройства, третья сразу сохраняет это разрешение.

The first command is not needed if you installed with `-g`. The second one removes the sound capture prompt that would
otherwise appear every time the device is turned on, and the third one saves this permission right away.

### Громкость музыки / Music volume

Музыку можно не убирать совсем, а оставить тихой: «Громкость музыки» → 5, 15, 30 или 50% от обычной. В режиме
«Заглушать» так же тихо остаётся и всё, что звучит вместе с музыкой.

Music does not have to disappear: “Music volume” → 5, 15, 30 or 50% of normal. In the “Mute” mode everything heard along
with the music stays at the same low volume.

## Что видно на экране / What you see on the screen

- **Значок в правом верхнем углу**: приложение работает. Выключить его можно в самом приложении, первой строкой.

  **Icon in the top right corner**: the app is running. To turn it off, open the app and use the first row.

- **Подпись рядом со значком**: музыка сейчас заглушена, приглушена или вырезается.

  **Message next to the icon**: music is being muted, lowered or removed right now.

И то и другое отключается в настройках. Когда вы выбираете строку настроек, рядом видно, что она делает.

Both can be turned off in the settings. When you select a settings row, its description is shown next to the list.

## Известные ограничения / Known limitations

В обоих режимах / In both modes:

- Звук, который устройство отдаёт на ресивер или саундбар в Dolby/DTS, не проходит через Android. Выберите в
  настройках звука устройства формат PCM или «Стерео».

  Sound that the device sends to a receiver or soundbar as Dolby/DTS does not pass through Android. Choose PCM or Stereo
  in the device sound settings.

- Пение похоже на речь, поэтому куски песен со словами могут проходить.

  Singing is similar to speech, so parts of songs with words may come through.

В режиме «Вырезать» / In the “Remove” mode:

- Звук выходит с небольшой задержкой, примерно 0,2–0,3 с.

  The sound comes out with a small delay, about 0.2–0.3 s.

- Вместе с другими звуками иногда слышно немного музыки, а в ритмичных песнях проскакивают отдельные удары барабанов.
  Ровный шум, например дождь или ветер, под громкую музыку может пропадать. Если это мешает, выберите «Другие звуки» →
  «Убирать».

  A little music sometimes comes through with the other sounds, and single drum hits slip through in rhythmic songs.
  Steady noise such as rain or wind may disappear under loud music. If the leftovers bother you, choose “Other sounds” →
  “Remove”.

- В приложениях, запретивших захват звука (например, Netflix), музыку вырезать нельзя: она заглушается.

  In apps that forbid sound capture (Netflix, for example), music cannot be removed: it is muted instead.

- На медленном устройстве приложение само переходит на более простую модель: голос остаётся, но музыки под ним слышно
  больше.

  On a slow device the app switches to a simpler model by itself: the voice stays, but more music is heard under it.

В режиме «Заглушать» / In the “Mute” mode:

- Музыка заглушается примерно через секунду: столько звука нужно модели. Голос возвращается быстрее, обычно за
  0,1 с (замер на эмуляторе), даже если он тише музыки. Иногда приложение принимает за голос ноту, и тогда музыка
  прорывается: обычно на треть секунды, изредка почти на секунду.

  Music is muted after about a second: the model needs that much sound. The voice comes back faster, usually within
  0.1 s (measured on an emulator), even when it is quieter than the music. Sometimes the app takes a note for a voice,
  and then music slips through: usually for a third of a second, rarely for almost a second.

- Быстрый возврат голоса чаще принимает пение за речь. Если это мешает, выберите «Возврат голоса» → «Осторожный»:
  песни глушатся лучше, но речь за громкой музыкой часто теряется.

  The fast voice return mistakes singing for speech more often. If this bothers you, choose “Voice return” → “Careful”:
  songs are muted better, but speech over loud music is often lost.

- В разговоре звук остаётся включённым ещё полторы секунды после последней фразы, чтобы он не дёргался в паузах.
  Музыка в это время слышна, а потом плавно стихает.

  In a conversation the sound stays on for one and a half seconds after the last phrase, so that it does not cut in and
  out during pauses. Music can be heard during that time and then fades out.

- Вместе с музыкой пропадают и другие звуки, которые звучат одновременно с ней: гром, дождь, шаги. Если они важны,
  выберите режим «Вырезать» или оставьте музыку тихой.

  Other sounds that play together with the music disappear too: thunder, rain, footsteps. If they matter to you, choose
  the “Remove” mode or keep the music quiet.

## Как устроено / How it works

| Часть / Part | Файл / File | Что делает / What it does |
|---|---|---|
| Прослушивание<br>Listening | `VisualizerSource.kt` | Берёт общий звук через `Visualizer` (сессия 0) и склеивает снимки в поток<br>Takes the overall sound from `Visualizer` (session 0) and stitches the snapshots into a stream |
| Распознавание<br>Recognition | `Classifier.kt`, `Detector.kt` | Модель YAMNet, 5 проверок в секунду, а пока звучит музыка, до 20: ещё и по звуку без музыки<br>YAMNet model, 5 checks per second, up to 20 while music is playing: it also checks the music-free sound |
| Быстрый голос<br>Fast voice | `VoiceSpotter.kt` | В режиме «Заглушать» отделяет голос от музыки моделью GTCRN. Как только голоса прибавилось, возвращает звук, а YAMNet по звуку без музыки проверяет, что это речь<br>In the “Mute” mode, separates the voice from the music with the GTCRN model. As soon as there is more voice, brings the sound back, and YAMNet then checks the music-free sound for speech |
| Выделение голоса<br>Voice extraction | `Gtcrn.kt`, `Separator.kt` | Модель GTCRN, посчитанная напрямую на Kotlin: в 8 раз быстрее универсального движка<br>GTCRN model computed directly in Kotlin: 8 times faster than a general-purpose engine |
| Решение<br>Decision | `Decider.kt` | Музыка, речь под музыку или музыки нет; проверяет быстрый голос<br>Music, speech over music or no music; double-checks the fast voice |
| Заглушение<br>Muting | `Muter.kt` | `DynamicsProcessing` на сессии 0; запасной вариант: громкость<br>`DynamicsProcessing` on session 0; the fallback is the volume |
| Вырезание<br>Removal | `CutEngine.kt`, `DeepVoice.kt`, `Sessions.kt` | Захватывает звук, отделяет голос двумя моделями (DPDFNet убирает музыку, GTCRN не теряет слов) и проигрывает его вместо оригинала<br>Captures the sound, separates the voice with two models (DPDFNet removes the music, GTCRN does not lose words) and plays it instead of the original |
| Другие звуки<br>Other sounds | `OtherSounds.kt` | Возвращает под музыку то, что заметно громче обычного уровня последней секунды: удары, шаги, животных<br>Brings back what stands out from the usual level of the last second: impacts, steps, animals |
| Служба и экраны<br>Service and screens | `GuardService.kt`, `MainActivity.kt` | Работа в фоне, настройки<br>Background work, settings |
| Приложения<br>Apps | `Apps.kt`, `AppsActivity.kt` | Узнаёт приложения для видео, показывает выбор, следит, чей звук играет<br>Recognizes video apps, shows the choice, tracks whose sound is playing |
| Поверх приложений<br>Over other apps | `Overlay.kt` | Значок в углу, подпись, вопрос о новом приложении<br>Corner icon, message, question about a new app |
| Автозапуск<br>Autostart | `Autostart.kt`, `BootInput.kt`, `BootJob.kt` | Включает службу вместе с устройством, есть обход для TCL<br>Starts the service with the device, with a workaround for TCL |
| Языки<br>Languages | `Lang.kt`, `res/values*` | Язык выбирается в приложении, по умолчанию английский<br>The language is chosen in the app, English by default |

Android отдаёт `Visualizer` звук с опозданием на всю задержку звукового тракта (на телевизоре это могут быть сотни
миллисекунд). `VisualizerLag.kt` уменьшает его через скрытый параметр эффекта; если система этого не позволит,
приложение работает, но речь возвращается позже.

Android gives `Visualizer` the sound late by the whole latency of the audio path (on a TV it can be hundreds of
milliseconds). `VisualizerLag.kt` reduces this with a hidden effect parameter; if the system does not allow it, the app
still works, but speech comes back later.

`Visualizer` стоит в цепочке эффектов раньше `DynamicsProcessing`, поэтому приложение слышит музыку и тогда, когда она
заглушена.

`Visualizer` comes before `DynamicsProcessing` in the effect chain, so the app hears the music even while it is muted.

## Сборка / Building

Нужны JDK 17, Gradle 8.11.1 и Android SDK 35.

You need JDK 17, Gradle 8.11.1 and Android SDK 35.

```
gradle :app:testDebugUnitTest :app:assembleRelease
```

Выпуски после `v1` называются `v1.0.1` (исправления), `v1.1.0` (новые возможности), `v2.0.0` (большие изменения).
Пробные сборки: `v1.0.1-test1`, `v1.0.1-test2`. Порядок обновлений задаёт `versionCode`, он всегда растёт.

Releases after `v1` are named `v1.0.1` (fixes), `v1.1.0` (new features), `v2.0.0` (major changes). Test builds:
`v1.0.1-test1`, `v1.0.1-test2`. The update order is set by `versionCode`, which always grows.

`NOMUSIC_BUILD_DIR` задаёт короткую папку сборки, если путь к проекту слишком длинный для Windows.

`NOMUSIC_BUILD_DIR` sets a short build folder if the project path is too long for Windows.

Ключ подписи берётся из `keystore/keystore.properties`, в репозитории этой папки нет. Без неё сборка подписывается
отладочным ключом и не установится поверх версии из Releases.

The signing key is taken from `keystore/keystore.properties`; this folder is not in the repository. Without it the build
is signed with a debug key and will not install over the version from Releases.

`testplayer` — вспомогательный проигрыватель для проверки на эмуляторе, в APK он не входит. Сценарии проверки описаны
в [tools/README.md](tools/README.md).

`testplayer` is a helper player for testing on an emulator; it is not part of the APK. The test scenarios are described
in [tools/README.md](tools/README.md) (in Russian).

## Модели / Models

- YAMNet, Google, Apache License 2.0 ([LICENSE-apache-2.0.txt](app/src/main/assets/LICENSE-apache-2.0.txt))
- DPDFNet, Ceva, Apache License 2.0 (веса сжаты до 8 бит / weights quantized to 8 bits)
- GTCRN, Rong Xiaobin, MIT ([LICENSE-gtcrn.txt](app/src/main/assets/LICENSE-gtcrn.txt))

  Веса для `Gtcrn.kt` лежат в `gtcrn.bin`. Их готовит `tools/gtcrn.js` из файла `gtcrn_simple.onnx` авторов модели.

  The weights for `Gtcrn.kt` are in `gtcrn.bin`. `tools/gtcrn.js` makes them from the model authors' `gtcrn_simple.onnx`.
