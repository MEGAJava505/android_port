# Прогресс Android Port

Последнее обновление: **18 августа 2026 года**  
Статус проекта: **активная разработка**  
Текущий общий прогресс: **примерно 57%**  
Осталось до полной цели: **примерно 43%**

Проценты являются инженерной оценкой, а не количеством закрытых пунктов. Полная цель — удобный Android launcher/runtime уровня сочетания JoiPlay и Winlator: от импорта пользовательской PC-игры до стабильного запуска, управления, сохранений и диагностики на реальном устройстве.

## Прогресс по направлениям

| Направление | Готовность | Состояние |
|---|---:|---|
| Фундамент launcher, импорт, индексирование, trust и IPC | 75–80% | Основная инфраструктура реализована и покрыта тестами |
| HTML5 / RPG Maker MV/MZ | 65–70% | Встроенный WebView runtime готов, нужен тест на Android-устройстве |
| Compatibility recipes | 70–75% | Подпись, fingerprint-привязка, установка, rollback и launch overlay готовы; добавлен первый APK-authenticated точный рецепт LonaRPG |
| LonaRPG / MKXP | 80–85% | Реальный runtime и save UI собраны; точный рецепт и audited Win32/KGL2/Bitmap слой готовы и host-проверены, но запуск самой игры на Android ещё не сертифицирован |
| Mad Island / Wine | 59–61% | Box64, headless Wine 11.0, x86_64 Vortek guest/fixture, полный ARM64 Vortek host и DXVK 2.6.1 x64 собраны из exact sources и строго проверены; same-UID listener и Box64 fixture упакованы в APK, но on-device context handshake, X/AHardwareBuffer presenter, DXVK frame, audio/input и Android execution ещё не подтверждены |
| Сенсорное управление | 15–20% | Контракты и профили начаты; полноценный virtual mouse/gamepad UI ещё нужен |
| Готовность к публичному release | 10–15% | Нужны device matrix, безопасность, CI/release signing, лицензии и документация |

## Что уже сделано

- [x] Импорт папок, отдельных файлов и ZIP/7z/TAR через Android Storage Access Framework.
- [x] Ограниченное безопасное индексирование без исполнения кода игры.
- [x] Защита импорта от path traversal, чрезмерной глубины, количества файлов и заявленного размера архивов.
- [x] Пассивное определение Ren'Py, RPG Maker, HTML5, LÖVE, Godot, Unity, GameMaker, Unreal и Windows PE.
- [x] PE parsing и версионированные fingerprints конкретных сборок игр.
- [x] Транзакционные managed game copies.
- [x] Runtime manifests, catalogs, проверка подписей, установка версий и rollback pins.
- [x] Binder runtime-контракт и цепочка `probe → create → prepare → launch`.
- [x] Read-only `content://` граница для передачи файлов игры runtime-модулю.
- [x] Встроенный offline WebView runtime для HTML5 и RPG Maker MV/MZ.
- [x] Внешняя передача `.love` и подготовленных LÖVE-папок приложению LÖVE for Android.
- [x] Диагностика, базовая работа с сохранениями и compatibility reports.
- [x] Пассивный анализ RGSS-скриптов на `Win32API`, native DLL и запуск внешних процессов.
- [x] Подписанные fingerprint-bound compatibility recipe packages.
- [x] SAF-импорт recipes, атомарное trusted-хранилище, несколько версий и точный rollback по digest.
- [x] Передача recipe ID, digest, disabled plugin paths, save paths, runtime options и launch arguments через IPC.
- [x] Ограничения версии runtime в recipes, например `>=1.5.0 <2.0.0`.
- [x] MKXP Android module с Binder service, VFS-materialization поверх `content://`, RGSS1/2/3 launch-plan parsing и fail-closed JNI boundary.
- [x] NDK source-only dependency slices для SDL2, PhysicsFS, fonts и audio codecs с ABI, статической linkage и 16 KiB ELF проверками.
- [x] Воспроизводимый Ruby MRI 3.1.7 cross-build для `arm64-v8a`/`x86_64`, проверка provenance/headers/ELF/symbols и fail-closed linkage в `libmkxp_runtime.so`.
- [x] SDL2 Android Activity boundary для render surface, touch/keyboard/gamepad input и lifecycle с передачей полного launch argument vector в native entry point.
- [x] Pinned mkxp-z 2.4.2 source graph с MRI RGSS bindings, MiniFFI, embedded assets/shaders, image/audio/font/encoding dependencies и реальным вызовом `SDL_main` для обеих ABI.
- [x] Ruby static extension closure с `zlib`, encodings/transcoders и fail-closed manifest/ELF verification; GNU libiconv/libcharset собраны из pinned sources.
- [x] Typed runtime-options overlay поверх game `mkxp.json`, fail-closed single-engine launch gate, deferred workspace cleanup и non-zero native exit diagnostics.
- [x] MKXP save persistence: RGSS root slots и recipe `savePaths` восстанавливаются до SDL, атомарно публикуются после join native thread, разделены по game/fingerprint и ограничены path/symlink/size policy.
- [x] Переносимые MKXP save snapshots: bounded digest-verified `.apmksave`, SAF export/import+restore UI, cross-process lock с runtime и защита active namespace от чужого build/traversal/case collision/corruption.
- [x] Воспроизводимый RGSS1/2/3 device-smoke gate: публичные synthetic Marshal/zlib/WAV/PNG fixtures, production Binder → SDL → mkxp-z, реальный Android key injection → RGSS `Input::C`, Activity `PAUSED → RUNNING`, bundled RTP lookup, font/non-ASCII encoding, audio, screenshot render и повторный запуск с восстановлением save; test APK компилируется, фактический connected run ожидает устройство.
- [x] APK-authenticated exact-fingerprint рецепт LonaRPG 0.8.8.3.2: строгий allowlisted Win32API слой, upstream CC0 KGL2 bridge, безопасная замена 32-bit `Bitmap` pointer tricks, отключение F1 hook и точные save mappings.
- [x] Windows fallback baseline: exact-source pins Winlator/Box64/Wine, воспроизводимые Android ARM64 Box64 и headless x86_64/Bionic Wine userspace, полный hash inventory, PE/ELF/16 KiB/provenance verifiers и dormant fail-closed Binder boundary.
- [x] Первый Wine graphics-profile baseline: exact Winlator/Vortek/Vulkan-Headers/DXVK sources, source-built x86_64 Vortek ICD и direct context fixture, полный ARM64 Vortek host, diagnostic-only same-UID context listener, deterministic DXVK 2.6.1 x64 DLLs и ARM64 Surface/system-Vulkan device gate; device handshake/X/frame/audio/input остаются отдельными gates.

## Текущий рабочий блок

**Windows fallback: проверенный headless Wine/Box64 bundle и первый нативный display/graphics profile.**

Release trust block завершён: в `ReleaseTrustRoots` закреплены независимые основной и резервный P-256 public keys; общий fail-closed revocation set применяется к runtime packages, catalogs и compatibility recipes; `ReleasePackageSigner` подписывает текущие форматы `.aprt` и `.aprecipe` через существующую canonicalization pipeline. Приватные ключи не входят в репозиторий, а типичные локальные key-файлы исключены через `.gitignore`.

10 августа официальный Linux NDK r28c и POSIX prerequisites использованы для cross-build Ruby MRI 3.1.7 и его необходимого static extension closure (`zlib`, encodings/transcoders). GNU libiconv/libcharset и оставшиеся image/encoding dependencies также собраны из pinned sources. CMake-адаптация повторяет проверенный upstream Meson source graph mkxp-z 2.4.2, генерирует embedded assets/shaders и связывает engine, MRI bindings и MiniFFI в `libmkxp_runtime.so`. `EngineAdapter::Run` теперь выставляет game root, передаёт полный argument vector и вызывает настоящий `SDL_main`; `engineLinked=true`.

Полностью собранные `arm64-v8a` и `x86_64` artefacts прошли Ruby/provenance verifiers, host CTest, Gradle unit/assemble/app compile и final ELF verifier. Проверены engine/RGSS/Ruby-extension symbols, ABI, static/shared linkage contract и 16 KiB `LOAD` alignment. Временная materialized game copy теперь отделена от постоянного `filesDir/mkxp-saves/active/<gameId>/<buildId>`: стандартные RGSS save slots и точные recipe paths восстанавливаются перед запуском и атомарно сохраняются только после SDL join. Ошибка публикации сохраняет recovery workspace вместо удаления единственной новой копии. Физическое Android-устройство и реальные RGSS1/2/3 игры ещё не тестировались, поэтому фактический успешный игровой запуск пока не заявляется.

11 августа active namespace подключён к `core:saves`: launcher создаёт проверяемый immutable snapshot, экспортирует canonical `.apmksave` через SAF, а импорт сначала полностью проверяет identity/paths/limits/tree digest и только затем транзакционно восстанавливает active saves. Runtime и launcher используют общий advisory lock-файл, поэтому prepare/persist не пересекаются с snapshot/restore между процессами. На карточке XP/VX/VX Ace добавлены отсутствовавшая кнопка запуска built-in MKXP и отдельные export/import actions; restore блокируется, пока игра активна.

Для ближайшего device gate добавлены детерминированные и свободно распространяемые synthetic RGSS1/2/3 проекты без Windows EXE/DLL/официального RTP. Генератор самостоятельно создаёт и проверяет Ruby Marshal 4.8 + zlib scripts, WAV, PNG, ZIP и SHA-256 manifest. Gate теперь ждёт Android Enter внутри RGSS, переживает реальный Activity pause/resume, загружает PNG только через локальный `RTP/<name>` search path, вызывает font rendering с Windows-1252 текстом для RGSS1 и UTF-8 для RGSS2/3, затем проверяет audio/render/save restore. Стандартные `RTP1/2/3` разбираются безопасно, а native adapter действительно передаёт выбранную кодировку в fail-closed downstream mkxp-z script transcoder. 8 host generator tests, runtime tests и сборка test APK успешны. `adb devices` пуст, поэтому сам connected test остаётся незачёркнутым и Android-совместимость ещё не заявляется.

Точная локальная сборка LonaRPG 0.8.8.3.2 исследована пассивно, без копирования игровых файлов. Встроенный рецепт совпадает только по SHA-256 `Data/Scripts.rvdata2` и `Game.ini`, выбирает существующий `mkxp-rgss`, отключает только несовместимый F1 hook, сохраняет 42 обычных слота, auto/doom saves и оба INI. Runtime принимает внутренний module ID только из жёсткого APK allowlist, материализует pinned CC0 `win32_wrap.rb`/`kgl2_wrap.rb` и локальные audited pre/postload scripts в зарезервированный session path; произвольный Ruby payload recipe передать не может. Неизвестные DLL fail closed, поэтому BitmapChanger переключается на предусмотренный Ruby fallback; ранний MiniFFI alias `Call` динамически направляется в безопасный `call`, а 32-bit `RtlMoveMemory` методы заменяются native-safe `raw_data` с преобразованием RGSS BGRA ↔ mkxp-z RGBA. Четвёртый synthetic RGSS3 instrumentation fixture проверяет этот слой на будущем устройстве.

12 августа зафиксирован первый проверяемый Windows-fallback слой. Winlator 11.1.0 используется только как архитектурный reference; Box64 0.4.5-1 и Wine 11.0 закреплены точными dereferenced commit SHA и получены source-only с проверкой лицензий. Box64 воспроизводимо собирается NDK r28c для Android `arm64-v8a`, strip-ится и проверяется по provenance, SHA-256, ELF64/AArch64, PIE, разрешённым Android dependencies и 16 KiB `LOAD` alignment. APK содержит ровно этот исполняемый файл как извлекаемый `libbox64.so` и точный MIT notice; отдельный `:wine_runtime` Binder service проверяет установленный digest и будущий полный `bundle.inventory`. Сервис намеренно не зарегистрирован как доступный runtime и всегда fail closed: Wine/rootfs, X/display, graphics, audio, input, isolated prefixes, saves и process supervision ещё не реализованы, Box64 не исполнялся.

17 августа завершён следующий host-checkpoint. Wine 11.0 экспортируется из exact Git tree и собирается для Android API 29: Unix/Bionic слой — NDK r28c, PE DLL/EXE — pinned `llvm-mingw` 20260616/LLVM 22.1.8. Для Bionic без source patch задаются `_GNU_SOURCE` и `strings.h`; устаревший несовместимый `wineandroid.drv` и graphics/audio/font/media integrations явно отключены, поэтому профиль остаётся headless. `tools/build_wine_android.py` создаёт нормализованный ignored bundle с Box64, Wine loader/server, Unix closure, 757 PE32+ x86_64 файлами, data/licenses и полным `bundle.inventory`; `tools/verify_wine_android.py` подтвердил 877 файлов, 569,410,004 байта, 30 stripped Android ELF, разрешённые dependencies и 16 KiB alignment.

Тот же bundle теперь детерминированно упаковывается `tools/package_wine_bundle.py` во внутренний data-artifact: локальный архив имеет 174,360,324 байта и SHA-256 `f95ebd2eab3442f302917eca3f55a650bfabf4034f0ef6b50df81f067fc8f448`. После проверки внешней подписи `.aprt` launcher передаёт только точный `wine-box64` artifact встроенному provisioner: bounded ZIP распаковывается во временный private-каталог, повторно проверяется по полному inventory, получает materialized modes и лишь затем атомарно заменяет активный bundle с сохранением старой версии при любой ошибке.

Headless gate теперь проходит production `RuntimeSessionLauncher → Binder → :wine_runtime`: обычные game probes остаются unsupported, а единственный exact internal probe/overlay контракт получает `PREPARING → READY → RUNNING` и запускает только `Box64 → wine64 → cmd.exe → exit 0`. Перед этим он через реальный `GameContentProvider` атомарно материализует ровно один bounded diagnostic-файл и удаляет ephemeral payload при закрытии. Executor ограничивает log/time, принудительно останавливается, вызывает `wineserver -k`, публикует terminal exit code и освобождает single-execution lease при stop/destroy. Provisioner, verifier и executor используют общий cross-process `.bundle.lock`; preflight кэшируется только по inventory generation, а прямо перед исполнением все 569 МБ обязательно перепроверяются под lock, который удерживается до завершения процесса.

Для будущего обычного запуска реализована отдельная fail-closed цепочка без включения routing: `WineContentMaterializer` bounded и атомарно копирует read-only `content://` дерево с защитой traversal/case collision/race размеров и `disabledPluginPaths`; `WineGameWorkspaceManager` резервирует session, проверяет x86_64 PE и объединяет ephemeral game tree с persistent `gameId + fingerprint` prefix lease; planner формирует shell-free `Box64 → wine64 → Game.exe` command; supervisor ограничивает log, управляет interruption и `wineserver -k`.

Первый graphics-profile теперь имеет собственный проверяемый source contract, отдельный от стабильного headless bundle. Exact Winlator app/Vortek/Gladio gitlinks, DXVK 2.6.1 и alsa-lib 1.2.13 получены source-only; `tools/audit_wine_profile_sources.py` проверяет ревизии, лицензии и ключевые X/Vortek/AServer границы. Новый ARM64 `libwine_display_probe.so` через настоящий `SurfaceView` и динамически gated system Vulkan проверяет loader/device 1.3, Android surface, `VK_KHR_swapchain`, graphics+present queue, surface formats и present modes. Независимый ELF verifier требует AArch64, только разрешённые Android dependencies, единственный JNI export, stripping и 16 KiB alignment. Opt-in device test теперь также запускает exact x86_64/Bionic context fixture через Box64 и требует guest marker плюс host `COMPLETED`, но без устройства он ещё не исполнялся. `WineGraphicsProfileGate` формально не позволяет build evidence подменить отсутствующие device context, X lifecycle, DXVK D3D11 frame, audio или input evidence. Сейчас проходят 66 JVM-тестов `runtime-wine`; normal routing по-прежнему закрыт.

Следующие непосредственные шаги: добавить Android window/AHardwareBuffer presenter и первый измеряемый кадр, затем провести DXVK D3D11 frame gate. Exact x86_64/Bionic guest fixture уже собран, упакован и включён в opt-in gate, но его Vortek handshake ещё должен выполниться на Android. Отдельно остаются Android audio/input bridges. На доступном устройстве нужно выполнить headless Wine Binder gate, Surface/Vortek fixture gate, четыре MKXP gate-теста и реальную пользовательскую LonaRPG-сборку. Normal routing откроется только после всех session-scoped evidence.

## Backlog по приоритету

### P0 — ближайшие обязательные блоки

- [x] Настроить основной и резервный release trust root.
- [x] Реализовать fail-closed revocation/отзыв скомпрометированных ключей.
- [x] Добавить безопасные утилиты подписи `.aprt` и `.aprecipe` без хранения приватных ключей в репозитории.
- [x] Реализовать source-built Android MKXP runtime с RGSS1/2/3, Binder service, VFS поверх `content://` и реальным `SDL_main`.
- [x] Подготовить детерминированные legal RGSS1/2/3 fixtures и автоматизированный connectedAndroidTest для render/lifecycle/save restore.
- [ ] Провести device smoke-test RGSS1/2/3 и подтвердить render/audio/input/lifecycle на Android.
- [ ] Довести и проверить RTP, runtime options, diagnostics и фактическое использование audio/fonts/encoding на играх (bounded bundled-RTP resolver, explicit script transcoding и deterministic gate реализованы; нужны device и реальные игры).
- [x] Реализовать ограниченный fail-closed Win32API/KGL2/Bitmap shim для fingerprinted LonaRPG build.
- [x] Создать exact-fingerprint recipe для LonaRPG и покрыть его host/build/synthetic instrumentation проверками.
- [ ] Запустить exact-fingerprint recipe на пользовательской LonaRPG 0.8.8.3.2 на Android и исправить фактические runtime-несовместимости.
- [ ] Оставить Wine fallback для неподдерживаемых native-зависимостей LonaRPG.

### P1 — Windows/Unity и удобство игры

- [ ] Реализовать ARM64 Wine runtime и слой запуска x86/x64 через Box64/Box86 или FEX (точные Android ARM64 Box64 и x86_64/Bionic Wine userspace source-built, проверены, упакованы и имеют атомарный provisioner/headless gate; Android execution pending).
- [ ] Добавить Wine prefixes, DXVK/WineD3D, graphics/audio/input bridges и обработку 4K/16K page size (persistent fingerprinted prefixes, exact source profile, ARM64 Surface/Vulkan probe, diagnostic same-UID Vortek listener и Box64 context fixture готовы; device handshake, X/presenter/DXVK/audio/input integration pending).
- [ ] Оформить Wine runtime как Binder service с per-game profiles (exact internal smoke lifecycle, bundle lock, bounded content workspace, persistent prefix, fixed launch plan и gated process supervisor готовы; profile selection, normal routing и Android execution pending).
- [ ] Создать профиль Mad Island: Unity x64, BepInEx/Doorstop, чистый запуск без модлоадера, DXVK и saves.
- [ ] Добавить D-pad, virtual mouse, левый/правый клик, wheel, экранную клавиатуру и gamepad mapping.
- [ ] Сделать редактор, импорт и экспорт профилей управления.

### P2 — сохранения и дополнительные движки

- [ ] Завершить discovery, snapshots, SAF export/import и fingerprint validation сохранений для Ren'Py, Unity и Wine (для MKXP active storage, snapshots и SAF round-trip реализованы; device validation pending).
- [ ] Усилить защиту save operations от symlink и traversal во всех runtime (MKXP active persistence уже fail-closed).
- [ ] Добавить версионированные Ren'Py runtime channels.
- [ ] Добавить встроенные EasyRPG и LÖVE runtime-модули.
- [ ] Позже рассмотреть Ruffle, KiriKiri и совместимые Godot runners.

### P3 — тестирование и выпуск

- [ ] Проверить Android 10–16, ARM64, страницы памяти 4K/16K, Adreno и Mali.
- [ ] Проверить low-memory, crash/restart, thermal throttling, FPS и расход батареи.
- [ ] Провести device smoke-test Web runtime и Binder boundary.
- [ ] Добавить тесты вредоносных архивов, runtime packages и recipes.
- [ ] Реализовать удаление runtime, очистку данных и миграции форматов.
- [ ] Доделать CI, release signing и воспроизводимую сборку релизов.
- [ ] Выбрать лицензию проекта и проверить лицензии всех runtime-компонентов.
- [ ] Подготовить privacy, runtime authoring и recipe authoring документацию.

## Статус LonaRPG

Готовность: **примерно 80–85%**.

Определено:

- RPG Maker VX Ace / RGSS3;
- присутствуют вызовы `Win32API`;
- присутствует native-зависимость `BitmapChanger_Optimization.dll`;
- обнаружены fullscreen/desktop-зависимые Win32-вызовы;
- EasyRPG не подходит, потому что это не RPG Maker 2000/2003.

Для запуска нужно:

1. Запустить четыре synthetic device gates и исправить найденные Android runtime-проблемы.
2. Протестировать точную пользовательскую сборку LonaRPG на ARM64 Android.
3. Проверить реальные save/load, input, RTP, audio, font/encoding и lifecycle сценарии.
4. При несовместимости расширять только fingerprint-bound audited adapter либо использовать Wine fallback.

## Статус Mad Island

Готовность: **примерно 20–25%**.

Определено:

- Unity x64 Windows build;
- присутствуют BepInEx/Doorstop-компоненты;
- специализированные HTML/RGSS/EasyRPG runtime не подходят;
- реалистичный маршрут — Wine + Box64 с отдельным профилем.

Для запуска нужно:

1. На ARM64 Android импортировать подписанный Wine/Box64 artifact и пройти собранный explicit production Binder instrumentation gate.
2. Проверить чистый запуск без BepInEx/Doorstop.
3. Подобрать DXVK/WineD3D настройки для Adreno и Mali.
4. Настроить virtual mouse, клавиатуру и gamepad.
5. Найти и подключить save paths.
6. Добавить ограничения памяти, FPS и разрешения экрана.
7. Провести тесты стабильности и производительности на реальном устройстве.

## Последние успешные проверки

Для Windows fallback checkpoint 12 августа выполнены:

- [x] Exact source acquisition Winlator/Box64/Wine — подтверждены pinned Git revisions и license digests; Wine annotated tag отдельно dereference-нут до commit `db11d0fe6a169c457e23d007e20404643d067aa8`.
- [x] `python -m unittest discover -s tests -p "test_build_box64_android.py" -v` и `python tools/validate_third_party.py` — 2/2 build-adaptation tests и полный component manifest успешны.
- [x] `python tools/build_box64_android.py` и `python tools/verify_box64_android.py --readelf <NDK llvm-readelf> --ndk <NDK>` — exact source build успешен; staged artifact SHA-256 `5ee4fff757594233670a7e2ac341f93ee2c4874bc6d711f365ee876c3e2f5428`, ELF64 AArch64 PIE, stripped, разрешённые dependencies и `LOAD Align 0x4000` подтверждены.
- [x] `gradlew.bat :runtime-wine:testDebugUnitTest :app:assembleDebug --no-daemon --console=plain` — `BUILD SUCCESSFUL` (128 tasks); 10/10 inventory/package verifier unit tests прошли.
- [x] `python tools/verify_wine_apk.py ...` и обновлённый `python tools/verify_mkxp_apk.py ...` — APK содержит точные Box64 bytes/license, только ARM64 Box64, извлекаемые native libraries, закрытый service в `:wine_runtime`; MKXP обеих ABI и `zipalign -P 16` сохранены.
- [x] `python -m unittest tests.test_build_wine_android -v` и `python tools/validate_third_party.py` — 4/4 Wine build-contract tests и полный component manifest успешны.
- [x] `tools/build_wine_android.py --from-install-root ...` и `tools/verify_wine_android.py ...` — exact-source headless Wine/Box64 bundle создан и полностью проверен: 877 файлов, 569,410,004 байта, 757 PE32+ x86_64, 30 stripped Android ELF, разрешённые dependencies и `LOAD Align >= 0x4000`.
- [x] `tools/package_wine_bundle.py` — deterministic archive создан и повторно прочитан: 877 файлов, 174,360,324 байта archive, SHA-256 `f95ebd2eab3442f302917eca3f55a650bfabf4034f0ef6b50df81f067fc8f448`; focused packager tests 4/4.
- [x] `gradlew.bat :runtime-wine:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest` — 54 Wine JVM-теста, app unit-тесты, APK и app instrumentation APK с content-aware explicit production Binder gate успешны.

Для завершённого mkxp-z + Ruby extensions + libiconv блока 10 августа выполнены:

- [x] `python3 tools/validate_third_party.py`, `python3 tools/verify_ruby_android.py ...` и `python3 tools/verify_libiconv_android.py ...` — обе ABI, provenance, headers, core/extension archives, ELF и required symbols подтверждены.
- [x] `cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests`, build и `ctest` — host CTest 1/1.
- [x] `gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain` — `BUILD SUCCESSFUL`, включая обе Android ABI и SDL argument framing test.
- [x] `python3 tools/verify_mkxp_native.py --readelf <Linux NDK llvm-readelf>` — подтверждены pinned sources/licenses, AArch64/x86-64, SDL Android JNI, mkxp-z/RGSS, Ruby extension symbols, linkage и 16 KiB `LOAD` alignment.
- [x] `gradlew.bat :app:assembleDebug` и `python tools/verify_mkxp_apk.py ...` — полный APK содержит извлекаемые MKXP/OpenAL библиотеки обеих ABI, закрытые Activity/service в `:mkxp_runtime` и проходит `zipalign -P 16`.
- [x] `gradlew.bat :runtime-mkxp:testDebugUnitTest` — MKXP save tests подтверждают RGSS1/2/3 discovery, exact recipe paths, build isolation, deletion propagation, bounded rollback и отсутствие двойного учёта overlapping paths; lifecycle test запрещает `exitCode` до `STOPPED`/`FAILED`.
- [x] `gradlew.bat :runtime-mkxp:assembleDebug :app:assembleDebug` и повторный `verify_mkxp_apk.py` после save/lifecycle интеграции — `BUILD SUCCESSFUL`, обе ABI и 16 KiB APK packaging сохранены.
- [x] `gradlew.bat -PskipAndroid :core:saves:test` — archive round-trip, immutable imported snapshot, wrong-build rejection, traversal/case-collision/trailing-data rejection и неизменность active saves подтверждены.
- [x] `gradlew.bat :core:saves:test :runtime-mkxp:testDebugUnitTest :app:compileDebugKotlin` и `:app:assembleDebug` — save lock/runtime/UI интеграция компилируется, unit suites и полный APK успешны.

Физический Android smoke-test не выполнялся. `engineLinked=true` и реальный `SDL_main` встроен; runtime-options overlay, lifecycle race guards и bounded save persistence покрыты исходным кодом/юнит-тестами, но успешный запуск RGSS-игры и фактическая запись saves не заявляются до проверки на устройстве.

Для release trust/signing блока выполнены точные команды:

- [x] `gradlew.bat -PskipAndroid :core:trust:test --no-daemon` — успешно, включая primary/backup roots, revocation и round-trip подписи `.aprt`/`.aprecipe`.
- [x] `gradlew.bat -PskipAndroid test --no-daemon` — успешно, полный набор JVM unit-тестов.
- [x] `gradlew.bat :app:compileDebugKotlin --no-daemon` — успешно, Android-интеграция release roots компилируется.

Изменённые файлы блока: `.gitignore`, `ReleaseTrustRoots.kt`, `ReleasePackageSigner.kt`, `CompatibilityRecipePackage.kt`, `RuntimePackageManager.kt`, `RuntimeCatalogManager.kt`, `ReleaseTrustAndSigningTest.kt`, `progress.md`.

Ограничения: физический Android smoke-test не выполнен; приватные primary/backup keys намеренно не хранятся в worktree; отзыв применяется статически и требует выпуска обновлённой версии приложения. Текущий глобальный приоритет — device validation уже собранного MKXP runtime и LonaRPG compatibility.

Ранее также проходили:

- [x] `./gradlew test --no-daemon`
- [x] `./gradlew :core:trust:test --no-daemon`
- [x] `./gradlew :core:runtime-api:test --no-daemon`
- [x] `./gradlew :runtime-ipc:assembleDebug --no-daemon`
- [x] `./gradlew :app:compileDebugKotlin --no-daemon`
- [x] `./gradlew :app:lintDebug --no-daemon`
- [x] `./gradlew :app:assembleDebug --no-daemon`

Физический Android smoke-test пока не выполнен: подключённого устройства или эмулятора нет.

## Правило обновления этого файла

После каждой существенной реализации нужно:

1. Обновить дату и общий процент, только если реально изменился объём готового продукта.
2. Перенести завершённые задачи в раздел «Что уже сделано».
3. Обновить текущий рабочий блок и приоритеты backlog.
4. Обновить отдельные статусы LonaRPG и Mad Island, если изменение влияет на них.
5. Записать выполненные проверки и явно отметить непроверенные на устройстве части.
6. Не считать инфраструктуру готовым игровым runtime до успешного запуска игры на Android.

## История: первый Android service-срез MKXP (состояние до native engine)

Следующий раздел сохранён как журнал промежуточного этапа. Он не описывает текущую готовность; актуальное состояние приведено в начале файла и в последних проверках выше.

Добавлен Android library-модуль `runtime-mkxp`, встроенный в приложение и существующую Binder-цепочку. Реализованы `MkxpRuntimeService` и lifecycle сессии `create → prepare → ready → launch/stop`, отдельная runtime Activity, bounded materialization дерева игры через read-only `content://` с пагинацией, лимитами файлов/байтов и применением `disabledPluginPaths`. `Game.ini` разбирается без исполнения кода; определяются RGSS1/2/3, scripts archive, RTP, encoding, runtime options и launch arguments. Save paths из fingerprint-bound recipe публикуются через IPC, диагностика доступна callback-ом и pipe.

Добавлен fail-closed JNI boundary: probe и launch возвращают `native-engine-unavailable`, если `libmkxp_runtime.so` не встроена. Поэтому этот блок является полноценной Android service/content/session/launch границей, но **не считается работающим игровым MKXP runtime**: исходники/бинарники MKXP, Ruby/RGSS, SDL/audio/fonts и NDK-сборка пока отсутствуют, игра на Android не запускалась.

Изменённые файлы этого блока:

- `settings.gradle.kts`, `app/build.gradle.kts`;
- `app/src/main/kotlin/io/github/megajava505/androidport/BuiltinRuntimeRegistry.kt`;
- `app/src/main/kotlin/io/github/megajava505/androidport/BuiltinWebRuntimeService.kt` (общий built-in target resolver теперь знает MKXP service);
- `runtime-ipc/src/main/kotlin/io/github/megajava505/androidport/runtimeipc/RuntimeBundleCodec.kt` (симметричное кодирование diagnostics);
- новый модуль `runtime-mkxp/`: manifest, Binder service, Activity/native boundary, content materializer, RGSS launch-plan parser и unit-тесты;
- `progress.md`.

Проверки:

- [x] `gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --console=plain` — успешно (`BUILD SUCCESSFUL`), включая RGSS1/2/3 defaults, RGSS3 options/RTP/arguments и отказы при mismatch/traversal.

Следующий приоритет полной цели: встроить и лицензированно зафиксировать реальный ARM64/x86_64 MKXP native engine через NDK/CMake, Ruby/RGSS1/2/3 и SDL audio/render/input; затем подключить fonts/encoding/RTP и провести первый device smoke-test. После этого — ограниченный Win32API shim и fingerprint-bound recipe LonaRPG. Текущая оценка общего прогресса остаётся около 35%, а MKXP — около 25–30%: добавлена существенная исполняемая Android-граница, но native engine отсутствует.

## История: Native MKXP integration foundation (bootstrap-этап)

Добавлена реальная NDK/CMake-сборка `libmkxp_runtime.so` для `arm64-v8a` и `x86_64`, но библиотека является только production bootstrap boundary, а не поддельным движком. JNI экспортирует версионированный bootstrap protocol, runtime version, фактический ABI, признак наличия engine и engine API version. Kotlin-граница валидирует все поля fail-closed; Binder probe, launch и diagnostics возвращают точные коды `native-bootstrap-unavailable`, `native-protocol-mismatch`, `native-version-mismatch`, `native-abi-unsupported`, `native-engine-unavailable` или `native-engine-api-mismatch`.

В репозитории не найдено vendored MKXP/Ruby/SDL source tree и не добавлялись сторонние бинарники. CMake намеренно прекращает конфигурацию, если указан upstream source directory без реализованного и проверенного adapter target. В `runtime-mkxp/docs/UPSTREAM_ENGINE_INTEGRATION.md` зафиксирован воспроизводимый лицензионный путь импорта исходников и зависимостей. Unit-тесты покрывают успешный capability contract и все fail-closed mismatch-сценарии.

Локальная установка NDK `28.2.13676358` была восстановлена штатным `sdkmanager`, после чего команда `gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain` завершилась успешно (`BUILD SUCCESSFUL in 42s`). CMake собрал bootstrap `.so` для обеих предусмотренных ABI, unit-тесты capability contract прошли, Android-модуль собран и приложение скомпилировано.

`llvm-readelf -lW` подтвердил для `arm64-v8a` и `x86_64`, что оба `LOAD` segment имеют `Align 0x4000` (16 KiB).

Следующий шаг полной цели: выбрать и зафиксировать разрешённые upstream MKXP + Ruby + SDL/audio/font dependencies, реализовать настоящий engine adapter и провести device smoke-test RGSS1/2/3. Игры по-прежнему не запускаются без фактического engine.

## Source pinning и native engine adapter boundary

Выбран и зарегистрирован исходный стек для будущей Android-сборки: mkxp-z, Ruby MRI, SDL2/image/ttf/sound, PhysicsFS, OpenAL Soft, FreeType, HarfBuzz, Ogg/Vorbis и libjpeg-turbo. Для каждого компонента в `third_party/components.toml` записаны официальный HTTPS source, неизменяемый 40-символьный Git revision, лицензия, ожидаемый license file, build/notices и статус `selected-not-acquired`. Это provenance-план: исходники и бинарники в worktree не добавлены, а официальный mkxp-z не заявляет Android как поддерживаемую платформу.

Добавлены `tools/validate_third_party.py` и fail-safe `tools/acquire_mkxp_sources.py`: первый проверяет обязательные поля, HTTPS, уникальность, SHA pins и статусы; второй не перезаписывает существующие каталоги, checkout-ит ровно объявленный revision и проверяет наличие license file. Автоматическая загрузка в этой итерации намеренно не выполнялась.

JNI bootstrap теперь связан с отдельной статической C++ целью `mkxp_engine_adapter`. Реальный adapter request валидирует bounded game root, RGSS generation 1–3 и encoding, имеет API version 1 и детерминированные status codes. Без полного upstream graph `IsEngineLinked=false`, а `Run` возвращает `kEngineSourcesUnavailable`; CMake также продолжает fail-closed отклонять простой source-dir без реализованного dependency graph. Host CTest покрывает RGSS1/2/3 и ошибочные запросы.

Проверки успешны: provenance validator; host CMake/MSVC build + CTest (1/1); Gradle unit/NDK/Android build (`BUILD SUCCESSFUL in 17s`) для `arm64-v8a` и `x86_64`; `llvm-readelf` подтвердил ELF64 AArch64/x86-64 и `LOAD Align 0x4000` у обеих `.so`.

Ограничение не изменилось: Ruby/SDL/audio/font codecs и сам mkxp-z ещё не приобретены и не собраны, `engineLinked=false`, RGSS-игры и устройство не тестировались. Следующий шаг — проверяемое приобретение pinned source по одному компоненту, сохранение лицензий, NDK cross-build базовых SDL/PhysFS/Ruby зависимостей и подключение реального mkxp-z entry point без включения HTTPS/OpenSSL до отдельной лицензионной проверки.

## Журнал изменений прогресса

- **2026-08-08:** выбран и закреплён source stack MKXP/Ruby/SDL/audio/font с provenance validation/acquisition tooling; добавлен собираемый C++ RGSS1/2/3 adapter boundary и host tests, при этом отсутствие engine остаётся fail-closed.
- **2026-08-08:** добавлен NDK/CMake/JNI bootstrap для `arm64-v8a` и `x86_64`, строгая capability/version/ABI/API валидация, тесты fail-closed контрактов и документированный путь разрешённого upstream source import; реальный MKXP engine отсутствует; bootstrap успешно собран и протестирован для обеих ABI.
- **2026-08-08:** добавлен `runtime-mkxp` Android module: Binder lifecycle, bounded `content://` materialization/VFS boundary, RGSS1/2/3 launch planning, options/arguments/save diagnostics и fail-closed JNI launch boundary; native MKXP ещё не встроен.
- **2026-08-08:** завершён release trust/signing блок: основной и резервный P-256 trust roots, статический fail-closed revocation, signing utilities и round-trip тесты `.aprt`/`.aprecipe`; следующий глобальный приоритет — Android MKXP runtime.
- **2026-08-08:** создан отдельный трекер; зафиксировано около 33% общей готовности, реализованный слой подписанных recipes и следующий блок release trust roots → MKXP.

## Acquisition и первый NDK dependency slice

Все 13 выбранных upstream-компонентов получены строго по одному через `tools/acquire_mkxp_sources.py` в локальный ignored cache `third_party/src/`: mkxp-z, Ruby MRI, SDL2, SDL2_image, SDL2_ttf, SDL_sound, PhysicsFS, OpenAL Soft, FreeType, HarfBuzz, libogg, libvorbis и libjpeg-turbo. Для каждого подтверждены detached immutable revision и ожидаемый license file. Acquisition выявил четыре неверных manifest pin: FreeType, HarfBuzz, libogg и libvorbis checkout-ились Git в другие commit SHA; manifest исправлен на фактически разрешаемые immutable revisions, после чего повторная acquisition успешно прошла. Исходники и build artifacts не добавлены в Git.

Первый воспроизводимый Android dependency slice теперь реально cross-build-ит SDL2 2.32.10 и PhysicsFS 3.2.0 из source cache как PIC static libraries для `arm64-v8a` и `x86_64`, без install/tests и без prebuilt `.so`. Обе библиотеки статически связаны с `libmkxp_runtime.so`; `native_dependency_probe.cpp` удерживает ссылки на API обеих зависимостей. CMake fail-closed требует source/license files. `engineLinked=false` сохранён: mkxp-z и Ruby ещё не связаны, игровой runtime отсутствует.

Добавлен `tools/verify_mkxp_native.py`, проверяющий pins, licenses, ELF machine, отсутствие shared SDL2/PhysicsFS linkage и 16 KiB `LOAD` alignment. Успешны: provenance validator; acquisition/ELF verifier; host CMake/CTest 1/1; полный host Gradle test (`BUILD SUCCESSFUL in 10s`); `:runtime-mkxp:assembleDebug` (`BUILD SUCCESSFUL in 2m 31s`) для обеих ABI. Следующий шаг — воспроизводимый Ruby prerequisite/cross-build и затем минимальный mkxp-z adapter entry point, не включая HTTPS/OpenSSL до отдельной проверки.

- **2026-08-08:** приобретены и проверены pinned upstream sources в ignored cache; SDL2 и PhysicsFS cross-built и статически связаны для arm64-v8a/x86_64 с ABI/linkage/16 KiB проверками; engine остаётся fail-closed.

## Ruby MRI Android prerequisite pipeline

Исследован официальный cross-compilation flow закреплённого Ruby MRI 3.1.7: `configure.ac` использует canonical build/host/target, обнаруживает Android через `__ANDROID__`, а в cross mode подставляет host `BASERUBY` как `MINIRUBY` с `<arch>-fake.rb`, не исполняя target binary. Для этого потока обязательны POSIX shell, Autoconf, Bison, GNU Make и рабочий host Ruby; одного Windows NDK Clang недостаточно.

Добавлены `tools/build_ruby_android.py` и `tools/verify_ruby_android.py`. Pipeline проверяет точный revision `0a3704f218f0aec7f92f3a46a2293175b0a7d2b3` и `COPYING`, экспортирует чистый snapshot через `git archive`, задаёт NDK API 29 для `arm64-v8a`/`x86_64`, отключает OpenSSL/JIT/docs, применяет детерминированные path/time flags и 16 KiB linker flags, а успешные archives допускает только в ignored staging с SHA-256 manifest. Отдельный verifier проверяет revision/license/digest, ELF machine всех объектов и обязательные Ruby embedding symbols.

На текущем Windows host preflight реально выполнен и остановил cross-build до создания artifacts: отсутствуют `autoconf`, `bison`, `make`, `ruby` и POSIX build environment/WSL2. Поэтому Ruby **не собран и не интегрирован**, CMake не потребляет Ruby artifacts, `engineLinked=false`, entry point mkxp-z не добавлялся. Существующие SDL2/PhysicsFS и bootstrap повторно успешно собраны и проверены для обеих ABI; host CTest 1/1 и host Gradle tests успешны.

Следующий шаг: выполнить тот же checked-in pipeline на Linux/WSL2 с доступным Linux NDK prebuilt, пройти `verify_ruby_android.py` для обеих ABI, и только после этого подключить проверенные static archives к native boundary. Реальный mkxp-z entry point остаётся последующим этапом; устройство и игровой запуск не тестировались.

- **2026-08-08:** реализован воспроизводимый Ruby MRI NDK cross-build/verification pipeline; Windows preflight честно зафиксировал отсутствие POSIX host prerequisites, поэтому Ruby не объявлен готовым и `engineLinked=false` сохранён.

## Параллельный font/text dependency slice

После документированного Ruby blocker продолжена доступная Windows+NDK ветка. По фактическому `mkxp-z/src/meson.build` движок напрямую требует `SDL2_ttf` и `freetype2`; SDL2_ttf использует HarfBuzz для shaping. Поэтому выбран минимальный корректный порядок без циклической font-конфигурации: **FreeType без HarfBuzz/опциональных codecs → HarfBuzz с FreeType helpers → SDL2_ttf с FreeType+HarfBuzz**. Audio slice отложен: mkxp-z требует не только Ogg/Vorbis/OpenAL Soft, но также SDL_sound и Theora, а Theora пока не входит в закреплённый source stack. SDL2_image также отложен до полного pinned codec graph.

FreeType 2.13.3, HarfBuzz 10.2.0 и SDL2_ttf 2.24.0 теперь cross-buildятся только из pinned verified sources как PIC static libraries для `arm64-v8a` и `x86_64` и статически входят в `libmkxp_runtime.so`. FreeType собран по FTL-пути без zlib/bzip2/png/brotli и без обратной HarfBuzz-интеграции; HarfBuzz — без utilities/subset/ICU/GLib/Cairo/Graphite2. `native_dependency_probe.cpp` удерживает реальные version/API symbols нового slice. Verifier дополнен проверкой ABI, лицензий/pins, отсутствия shared SDL2/PhysicsFS/SDL2_ttf/FreeType/HarfBuzz linkage, обязательных symbols и 16 KiB alignment. HTTPS/OpenSSL не включались.

Проверки успешны: provenance validator; host CTest 1/1; полный host Gradle test; `:runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin`; native verifier для обеих ABI. Ruby остаётся pending до POSIX/WSL2 host, `engineLinked=false`, mkxp-z/RGSS loop отсутствует, устройство и игры не тестировались. Следующий доступный шаг — закрепить недостающие transitive sources для полного audio slice (прежде всего Theora) либо отдельно интегрировать libjpeg-turbo и ограниченный SDL2_image codec set после provenance/license проверки всего выбранного graph.

- **2026-08-08:** параллельно Ruby blocker интегрирован pinned font/text slice FreeType → HarfBuzz → SDL2_ttf для arm64-v8a/x86_64 со static-symbol/linkage/license/ABI/16 KiB проверками; `engineLinked=false` сохранён.

## Аудит C++/NDK и audio dependency slice

9 августа проведена независимая проверка существующего C++ слоя против P0-цели MKXP. Вывод: **C++ и Android NDK здесь необходимы и архитектурно корректны** для mkxp-z, Ruby/RGSS, SDL и ABI-specific библиотек; однако текущий код остаётся честным bootstrap/adapter layer, а не уже работающим MKXP runtime.

Исправлены найденные проблемы: `Sound_GetLinkedVersion` вызывается по настоящему API SDL_sound через output struct, OpenAL проверяется через `alcGetIntegerv(..., ALC_MAJOR_VERSION, ...)`, native adapter ограничивает число arguments до 128 и принимает только `UTF-8`, `WINDOWS-1252` или `SHIFT_JIS`. Host CTest расширен этими отказами. CMake gate для будущего engine теперь распознаёт реальный upstream mkxp-z Meson project (`meson.build` и `src/main.cpp`), а не ошибочно требует несуществующий upstream `CMakeLists.txt`.

Проверка также выявила, что рабочее дерево уже собирало Ogg, Vorbis, Theora, SDL_sound и OpenAL Soft, хотя предыдущая запись прогресса ещё называла audio slice отложенным. `third_party/components.toml` и документация приведены к фактическому состоянию: non-LGPL части входят статически, `libopenal.so` остаётся отдельно пакетируемой LGPL библиотекой. Verifier теперь требует эту shared dependency, а не только запрещает случайные shared SDL/font libraries.

Подтверждено 9 августа: `python tools/validate_third_party.py`; host CTest 1/1; `:runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin`; `python tools/verify_mkxp_native.py --readelf <NDK llvm-readelf>`. Обе ABI успешно собраны и прошли 16 KiB/ELF/linkage checks. WSL2 доступен, но в Ubuntu отсутствуют `autoconf`, `bison` и host Ruby, поэтому source-only Ruby pipeline и реальный mkxp-z/RGSS entry point остаются следующим обязательным P0 шагом.

- **2026-08-09:** выполнен аудит и исправление C++/NDK MKXP boundary; устранены ошибки SDL_sound/OpenAL, усилены native проверки и синхронизированы provenance/docs с фактически собранным audio dependency slice. `engineLinked=false` сохранён, игровой запуск не заявляется.
- **2026-08-10:** Ruby MRI 3.1.7 реально cross-built, верифицирован и статически связан для обеих Android ABI; добавлена pinned SDL2 Activity/surface/input lifecycle boundary и полная передача launch arguments. Host/Gradle/NDK/ELF проверки успешны; mkxp-z loop и device run ещё отсутствуют.

## 2026-08-18 — Source-built Vortek guest/host и DXVK x64

Графический Wine-профиль перешёл от source-only описания к проверенным бинарным
компонентам. Exact Vortek guest собран как x86_64/Bionic Vulkan ICD с динамическим
app-private socket path, bounded CLOEXEC SCM_RIGHTS, двумя обязательными ICD
export и без Xlib/host Vulkan зависимости. DXVK 2.6.1 собран из exact source и
четырёх exact gitlink-деревьев pinned llvm-mingw: D3D9, D3D10Core, D3D11 и DXGI
имеют deterministic zero PE timestamps, проверенные imports/exports, security
flags, лицензии и hashes.

Из exact Winlator app source собран полный ARM64/Bionic Vortek host размером
290,984 байта и SHA-256
`9f502a88e51b3c0e257b5abc2b4dd2ad72fe37889102c3e741f4d509322095ea`.
Он использует system Vulkan без adrenotools/custom driver, exact Vulkan-Headers
1.3.302, stripping и 16 KiB `LOAD` alignment. В дополнение к loader probe теперь
экспортирован diagnostic-only сервер: только app-private Unix path, один
same-UID клиент, один context, bounded 64 MiB extra data, stop через eventfd.
Ring setup/cleanup, очередь extra-data и nested command headers усилены; verifier
разрешает ровно четыре Android Port JNI export и по-прежнему запрещает Winlator
JNI/adrenotools/linked `libvulkan`.

Gradle проверяет host manifest и SHA до конфигурации, пакует `.so` рядом с
Box64, а `WineDisplayProbeDeviceTest` теперь одновременно требует реальный
Surface/Vulkan 1.3 present path, Vortek host system loader и запуск listener.
Успешны 5 host build/verifier Python tests, strict actual verifier, 64/64
`runtime-wine` JVM tests, app androidTest compilation и debug APK assembly.
APK содержит exact staged host bytes с тем же SHA-256. Устройства нет: listener
не запускался, x86_64 guest context handshake, X/AHardwareBuffer frame, DXVK
frame, Wine, audio и input не исполнялись; normal route и Mad Island закрыты.

## 2026-08-18 — Direct Vortek guest context fixture

Guest build теперь дополнительно выпускает project-owned x86_64/Bionic PIE
`vortek_context_fixture`. Он напрямую загружает exact ICD, согласует interface 3,
требует Vulkan 1.3, создаёт и уничтожает один instance и печатает фиксированный
success marker только после дополнительного синхронного protocol barrier. Guest
startup усилен полными проверками полученных FD и очисткой частично созданных
context/ring ресурсов. Строгий verifier проверяет fixture interpreter,
dependencies, stripping, non-exec stack и 16 KiB alignment.

Canonical guest ICD — 352,600 bytes, SHA-256
`59c0bf7064a4c491dc1a886c1bbb71aebe15525dbee33e2e42c3d5f26e5abcda`;
fixture — 6,584 bytes, SHA-256
`1263513cf1e6ad296e5b855b43df854e7679f65e07f339d590ff10169e8df9f0`.
Gradle fail-closed проверяет оба manifest digest и пакует их в diagnostic assets.
`WineVortekGuestProbe` проверяет packaged Box64, безопасно извлекает exact assets
в app-private каталог, ограничивает время/лог/окружение и принимает результат
только при exit 0, точном guest marker и host state `COMPLETED`. Device test
требует этот результат. Прошли 5/5 focused Python tests, strict actual verifier,
66/66 Wine JVM tests, androidTest compilation, debug APK assembly; все host/guest
APK entries побайтово совпали со stage. Без устройства fixture не запускался,
поэтому context handshake пока не является execution evidence.
