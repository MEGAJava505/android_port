# Android Port — журнал автономной разработки

Этот файл хранит последовательную историю выполненной работы: выбранный этап, внесённые изменения, результаты проверок, известные ограничения и следующий шаг.

Правила ведения:

- новая существенная работа добавляется отдельной записью;
- записи не заменяют `progress.md` и `deep-research-report.md`;
- `progress.md` остаётся сводкой фактической готовности и приоритетов;
- здесь фиксируются подробности каждой автономной итерации;
- незавершённая инфраструктура не отмечается как готовый runtime;
- приватные ключи, секреты и пользовательские игровые файлы не записываются.

---

## 2026-08-08 — начало постоянного журнала

### Общая цель

Продолжать Android Port до полной цели из `deep-research-report.md`, сохраняя существующую архитектуру и пользовательские изменения.

### Уже завершённые последние этапы

1. Release trust roots, статический revocation и signing utilities для `.aprt`/`.aprecipe`.
2. Первый Android MKXP vertical slice:
   - модуль `runtime-mkxp`;
   - Binder service и lifecycle сессии;
   - Activity;
   - bounded materialization поверх read-only `content://`;
   - разбор RGSS1/2/3 `Game.ini`;
   - runtime options, arguments, recipe disabled/save paths;
   - diagnostics;
   - fail-closed JNI boundary;
   - интеграция в launcher registry и target resolution.

### Последняя успешная проверка

```text
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --console=plain
BUILD SUCCESSFUL
```

### Текущее ограничение

Настоящий native MKXP engine, Ruby/RGSS и SDL-зависимости пока не встроены. Runtime корректно отказывает с `native-engine-unavailable` и ещё не считается готовым к запуску игр.

### Следующий этап

Интеграция реального native MKXP слоя через Android NDK/CMake для поддерживаемых ABI, затем fonts/audio/input/RTP и device smoke-test.

---

## 2026-08-08 — NDK/CMake/JNI foundation для MKXP

### Этап

Создан следующий честный вертикальный срез native MKXP integration foundation без имитации отсутствующего движка.

### Действия

- Исследованы `runtime-mkxp`, `third_party`, Gradle/SDK состояние и рабочее дерево Git; vendored исходники MKXP, Ruby, SDL и native engine binaries в репозитории не обнаружены.
- `runtime-mkxp` подключён к Android NDK/CMake; задана сборка `libmkxp_runtime.so` для `arm64-v8a` и `x86_64`, C++20, строгие warnings и linker page size 16 KiB.
- Реализован JNI bootstrap, который сообщает protocol version, runtime version, фактический ABI, engine-linked capability и engine API version. Bootstrap намеренно сообщает отсутствие engine, а `nativeRun` отказывает.
- Kotlin boundary валидирует загрузку, protocol, version, ABI, наличие engine и engine API. Binder probe/launch/diagnostics используют детерминированные fail-closed коды вместо проверки одного факта загрузки `.so`.
- Добавлены unit-тесты успешного capability contract и отказов при load/protocol/version/ABI/engine/API mismatch.
- Добавлен `runtime-mkxp/docs/UPSTREAM_ENGINE_INTEGRATION.md` с воспроизводимым путём лицензированного source import. CMake прекращает конфигурацию при попытке указать source tree до появления проверенного adapter target.

### Результат

Сформирована production-quality native build/bootstrap граница и точный контракт будущего MKXP engine. Это не работающий MKXP: Ruby/RGSS, SDL render/input/audio, fonts и настоящий launch loop отсутствуют; игры не заявляются запускаемыми.

### Команды и проверки

```text
git -c safe.directory="E:/Projects/Antigravity Projects/andoroid launcher" status --short
where /r . CMakeLists.txt & where /r . *.cpp & where /r . *.so
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
"%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat" --install "ndk;28.2.13676358"
```

Первый запуск корректно выявил незавершённую локальную установку NDK (`source.properties` отсутствовал). NDK `28.2.13676358` восстановлен штатным `sdkmanager`; повторная команда завершилась `BUILD SUCCESSFUL in 42s`: unit-тесты прошли, CMake собрал `libmkxp_runtime.so` для `arm64-v8a` и `x86_64`, `runtime-mkxp` собран, `app:compileDebugKotlin` успешен.

### Ограничения

- Upstream MKXP/Ruby/SDL не vendored; сомнительные бинарники не скачивались и не добавлялись.
- `llvm-readelf -lW` подтвердил `LOAD Align 0x4000` для собранных `arm64-v8a` и `x86_64` библиотек.
- Device smoke-test отсутствует.

### Следующий шаг полной цели

Выбрать разрешённые и закреплённые по revision upstream MKXP, Ruby и SDL/audio/font dependencies, внести notices в `third_party/components.toml`, реализовать настоящий engine adapter для RGSS1/2/3 и провести smoke-test на ARM64 Android. После фактического запуска перейти к RTP/fonts/encoding/audio/input и адаптеру LonaRPG с Wine fallback для несовместимых Win32/DLL зависимостей.

---

## 2026-08-08 — pinned upstream provenance и C++ RGSS adapter boundary

### Этап

Выбран воспроизводимый лицензионный source stack и реализован следующий реально собираемый native adapter block без ложного объявления готового MKXP engine.

### Сделано

- Проверены актуальные официальные upstream repositories и лицензии mkxp-z, Ruby, SDL и audio/font/image dependencies. Установлено, что официальный mkxp-z документирует desktop platforms, но не Android; Android-интеграция остаётся downstream-задачей.
- Через `git ls-remote` проверены immutable revisions. В `third_party/components.toml` зарегистрированы mkxp-z, Ruby MRI, SDL2/image/ttf/sound, PhysicsFS, OpenAL Soft, FreeType, HarfBuzz, libogg/libvorbis и libjpeg-turbo: source, revision, license, license file, notices, build plan и честный статус `selected-not-acquired`.
- Добавлен provenance validator `tools/validate_third_party.py` и fail-safe acquisition utility `tools/acquire_mkxp_sources.py`. Утилита запрещает перезапись, checkout-ит точный SHA и проверяет объявленный license file; исходники в этой итерации не загружались.
- Реализованы `mkxp_engine_adapter.h/.cpp`: стабильный API version 1, bounded launch request, RGSS generation 1–3, encoding validation и детерминированные native status codes.
- Adapter собирается отдельной CMake static library и связан с JNI. `engineLinked` берётся из adapter capability; без полного engine graph остаётся false, а запуск возвращает `kEngineSourcesUnavailable`.
- Добавлен host CMake/CTest, проверяющий RGSS1/2/3, invalid root/generation/encoding и обязательный fail-closed результат без engine sources.
- Обновлена документация интеграции upstream.

### Результат

Получена проверяемая цепочка `pinned provenance → safe acquisition → tested C++ adapter → JNI`. Она собирается для двух Android ABI и строго отделяет bootstrap/adapter от настоящего движка. MKXP/Ruby/SDL ещё не встроены, поэтому запуск игр не заявляется.

### Команды и проверки

```text
git ls-remote <official repositories> <tags/HEAD>
python tools/validate_third_party.py
cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests
cmake --build build/mkxp-adapter-tests --config Debug
ctest --test-dir build/mkxp-adapter-tests -C Debug --output-on-failure
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
llvm-readelf -hW/-lW <arm64-v8a and x86_64 libmkxp_runtime.so>
```

Результаты: provenance manifest валиден; host adapter test 1/1 пройден; Gradle/NDK/Android build — `BUILD SUCCESSFUL in 17s`; ELF — AArch64 и x86-64, все `LOAD` имеют alignment `0x4000`.

### Ограничения

- Pinned entries имеют статус `selected-not-acquired`; исходники, непроверенные бинарники, RTP и игровые данные не добавлялись.
- Полный transitive codec/image stack ещё надо зафиксировать перед его включением в сборку.
- `ANDROID_PORT_MKXP_ENGINE_LINKED` не определён, `engineLinked=false`; реальный MKXP loop, Ruby bindings, render/audio/input/fonts отсутствуют.
- Device smoke-test и фактический запуск RGSS1/2/3 не выполнены.

### Следующий шаг полной цели

По одному приобрести и проверить pinned source checkouts, сохранить upstream license/notices, затем реализовать NDK cross-build SDL2/PhysicsFS и Ruby prerequisites для обеих ABI. После этого адаптировать реальный mkxp-z entry point к существующему adapter API; HTTPS/OpenSSL оставить выключенным до отдельной GPLv3/compliance проверки.

---

## 2026-08-08 — acquisition upstream и первый NDK cross-build dependency slice

### Acquisition outcome

Через существующий `tools/acquire_mkxp_sources.py`, строго последовательно и без перезаписи, в ignored cache `third_party/src/` получены и проверены: mkxp-z, Ruby MRI, SDL2, SDL2_image, SDL2_ttf, SDL_sound, PhysicsFS, OpenAL Soft, FreeType, HarfBuzz, libogg, libvorbis и libjpeg-turbo. Для каждого checkout проверены detached HEAD, точный immutable revision и объявленный license file. Source cache и build outputs остаются исключёнными `.gitignore`; prebuilt-библиотеки не использовались.

Acquisition fail-closed выявил ошибочные pins FreeType, HarfBuzz, libogg и libvorbis: Git разрешал запрошенные значения как сокращённые object IDs и после checkout выдавал другой полный commit SHA. Manifest исправлен на фактические полные immutable revisions; повторные acquisition успешно подтвердили лицензии. На Windows аварийная очистка `.partial` столкнулась с read-only Git pack files; каталоги безопасно удалены после снятия атрибутов, пользовательские данные не затронуты.

### Что cross-built

В `runtime-mkxp/src/main/cpp/CMakeLists.txt` добавлен воспроизводимый source-only slice SDL2 2.32.10 + PhysicsFS 3.2.0. Обе зависимости собираются NDK как PIC static libraries для `arm64-v8a` и `x86_64`, tests/install/shared targets выключены. `native_dependency_probe.cpp` ссылается на API SDL2 и PhysicsFS, после чего static archives входят в `libmkxp_runtime.so`. При отсутствии checkout или license CMake прекращает конфигурацию. `ANDROID_PORT_MKXP_ENGINE_LINKED` не определён, поэтому `engineLinked=false` и настоящий mkxp/Ruby loop отсутствует.

### Команды и результаты

```text
python tools/acquire_mkxp_sources.py "<component>" third_party/src/<directory>
python tools/validate_third_party.py
gradlew.bat :runtime-mkxp:assembleDebug --no-daemon --no-configuration-cache --console=plain
python tools/verify_mkxp_native.py --readelf "%LOCALAPPDATA%\Android\Sdk\ndk\28.2.13676358\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe"
cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests
cmake --build build/mkxp-adapter-tests --config Debug
ctest --test-dir build/mkxp-adapter-tests -C Debug --output-on-failure
gradlew.bat -PskipAndroid test --no-daemon --no-configuration-cache --console=plain
```

Результаты: все 13 доступных upstream checkout получены; provenance validator успешен; Android build успешен за 2m31s для двух ABI; verifier подтвердил pins/licenses, AArch64/x86-64, отсутствие shared SDL2/PhysicsFS dependencies и `LOAD` alignment не ниже `0x4000`; host CTest 1/1; host Gradle tests — `BUILD SUCCESSFUL in 10s`. SDL2 выдаёт только upstream deprecation warning для `ASensorManager_getInstance`.

### Ограничения и следующий шаг

Собраны только SDL2 и PhysicsFS. Ruby, mkxp-z, codecs, font/audio stack пока лишь приобретены, не интегрированы. Устройство не подключалось; игры не запускались. Следующий проверяемый блок — host-generated Ruby prerequisites и воспроизводимый Ruby NDK cross-build для обеих ABI, затем минимальный реальный mkxp-z adapter entry point. HTTPS/OpenSSL остаётся выключенным до отдельной лицензионной проверки.

---

## 2026-08-08 — воспроизводимый Ruby MRI prerequisite pipeline и Windows blocker

### Этап

Следующим приоритетом исследован и реализован production-quality pipeline Ruby MRI 3.1.7 для Android NDK `arm64-v8a`/`x86_64`. Интеграция ограничена только реально построенными artifacts; поскольку Ruby artifacts на текущем host не получены, native boundary не изменён и `engineLinked=false` сохранён.

### Исследование upstream flow

Проверен acquired ignored checkout Ruby на revision `0a3704f218f0aec7f92f3a46a2293175b0a7d2b3` и наличие `COPYING`. В закреплённом `configure.ac` подтверждены `AC_CANONICAL_BUILD/HOST/TARGET`, Android detection через compile-time `__ANDROID__` и официальный cross mode: при `cross_compiling=yes` host `BASERUBY` становится `MINIRUBY` с `<arch>-fake.rb`; target Ruby не должен исполняться. Build graph использует `MINIRUBY` для host-generated VM/encoding/extension prerequisites. Следовательно, нужны POSIX shell, Autoconf, Bison, GNU Make и рабочий host Ruby, помимо NDK toolchain.

### Реализация

- Добавлен `tools/build_ruby_android.py`: ранняя fail-closed проверка revision/license/host tools/NDK; чистый export точного SHA через `git archive`; отдельные build roots для ABI; NDK API 29; source-only static build; OpenSSL, JIT и docs отключены; `SOURCE_DATE_EPOCH`, `LC_ALL`, `TZ`, `-ffile-prefix-map` и 16 KiB linker flags заданы детерминированно.
- Успешные outputs предусмотрены только в ignored `third_party/staged/Ruby/<abi>` вместе с `COPYING`, target metadata и SHA-256. Source checkout не изменяется.
- Добавлен `tools/verify_ruby_android.py`: проверка source revision/license, staged provenance/digest, ELF machine всех archive objects и symbols `ruby_init`, `ruby_options`, `ruby_cleanup`.
- Обновлены `.gitignore`, `third_party/components.toml` и `runtime-mkxp/docs/UPSTREAM_ENGINE_INTEGRATION.md`.
- CMake намеренно не подключён к Ruby staging: непостроенные или непроверенные archives не могут попасть в `libmkxp_runtime.so`; настоящий mkxp-z entry point не добавлялся.

### Фактический результат и blocker

На Windows preflight выполнил проверку pinned source и NDK, после чего завершился до генерации/сборки: в host PATH отсутствуют `autoconf`, `bison`, GNU `make`, `ruby`; WSL2/POSIX environment также недоступен. Это объективно блокирует официальный Ruby Autoconf/GNU Make flow и host-generated prerequisites в этой итерации. Ruby для Android **не собран**, verifier Ruby archives не запускался из-за отсутствия artifacts, интеграции Ruby нет.

### Команды и проверки

```text
python -m py_compile tools\build_ruby_android.py tools\verify_ruby_android.py
python tools\validate_third_party.py
git -C third_party/src/Ruby rev-parse HEAD
python tools\build_ruby_android.py --check-only --ndk "%LOCALAPPDATA%\Android\Sdk\ndk\28.2.13676358"
cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests
cmake --build build/mkxp-adapter-tests --config Debug
ctest --test-dir build/mkxp-adapter-tests -C Debug --output-on-failure
gradlew.bat -PskipAndroid test --no-daemon --no-configuration-cache --console=plain
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
python tools\verify_mkxp_native.py --readelf "%LOCALAPPDATA%\Android\Sdk\ndk\28.2.13676358\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe"
```

Результаты: scripts компилируются Python; provenance validator успешен; Ruby SHA и `COPYING` подтверждены; preflight ожидаемо и рано сообщил точный blocker; host CTest 1/1; host Gradle tests — `BUILD SUCCESSFUL in 10s`; Android unit/NDK/app compilation — `BUILD SUCCESSFUL in 18s`; native verifier повторно подтвердил AArch64/x86-64, static SDL2/PhysicsFS linkage и `LOAD` alignment не ниже `0x4000`.

### Ограничения и следующий шаг

Ruby, RGSS bindings и mkxp-z loop отсутствуют; `engineLinked=false`. Device test не выполнялся, игровой запуск не заявляется. Следующий шаг — запустить checked-in pipeline на Linux/WSL2 POSIX host с Linux NDK prebuilt и нужными host tools, получить обе static archives, пройти `verify_ruby_android.py`, затем честно подключить только эти проверенные artifacts к adapter boundary. Реальный mkxp-z entry point добавлять после Ruby и полного dependency graph.


---

## 2026-08-08 — параллельный NDK font/text slice после Ruby blocker

### Выбор и порядок зависимостей

После повторного чтения `progress.md` и последней записи журнала Ruby integration оставлена pending до POSIX/WSL2 build. По фактическому `third_party/src/mkxp-z/src/meson.build` mkxp-z напрямую требует `SDL2_ttf` и `freetype2`; SDL2_ttf использует HarfBuzz для shaping. Выбран содержательный доступный slice: **FreeType → HarfBuzz → SDL2_ttf**. Чтобы исключить цикл FreeType↔HarfBuzz, FreeType сначала собирается без HarfBuzz и незакреплённых optional codecs, затем HarfBuzz — с FreeType helpers, затем SDL2_ttf — с обоими.

Audio slice пока не выбран: фактический graph mkxp-z одновременно требует OpenAL, Ogg/Vorbis, SDL_sound и Theora; Theora отсутствует в текущем pinned manifest. SDL2_image также требует заранее определить и закрепить полный codec subset. HTTPS/OpenSSL не включались.

### Реализация

- `runtime-mkxp/src/main/cpp/CMakeLists.txt`: добавлены fail-closed source/license checks и source-only PIC static builds FreeType 2.13.3, HarfBuzz 10.2.0 и SDL2_ttf 2.24.0 для `arm64-v8a`/`x86_64`.
- FreeType: отключены zlib, bzip2, PNG, Brotli и HarfBuzz-in-FreeType; используется FTL license path.
- HarfBuzz: отключены utilities, subset, ICU, GLib/GObject, Cairo и Graphite2; включены FreeType helpers.
- SDL2_ttf собран из закреплённых `SDL_ttf.c/.h` и связан с SDL2, FreeType и HarfBuzz.
- `native_dependency_probe.cpp` удерживает API/version references SDL2, PhysicsFS, SDL2_ttf, FreeType и HarfBuzz; Android-only anchor не ломает host adapter CTest.
- `tools/verify_mkxp_native.py`: добавлены обязательные symbols `SDL_GetVersion`, `PHYSFS_getLinkedVersion`, `TTF_Linked_Version`, `FT_Init_FreeType`, `hb_version`; запрещены shared dependencies SDL2/PhysicsFS/SDL2_ttf/FreeType/HarfBuzz; сохранены pin/license, ELF machine и 16 KiB LOAD checks.
- `third_party/components.toml` и `progress.md` обновлены; ignored source cache и пользовательские изменения сохранены.

### Команды и результаты

```text
python tools\validate_third_party.py
cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests
cmake --build build/mkxp-adapter-tests --config Debug
ctest --test-dir build/mkxp-adapter-tests -C Debug --output-on-failure
gradlew.bat -PskipAndroid test --no-daemon --no-configuration-cache --console=plain
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
python tools\verify_mkxp_native.py --readelf "%LOCALAPPDATA%\Android\Sdk\ndk\28.2.13676358\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe"
```

Результаты: provenance validator успешен; host CTest 1/1; host Gradle tests — `BUILD SUCCESSFUL in 11s`; Android unit/NDK/app compile — `BUILD SUCCESSFUL in 20s`; обе ABI собраны; native verifier подтвердил pins/licenses, требуемые symbols, AArch64/x86-64, отсутствие shared linkage и `LOAD` alignment не ниже `0x4000`. Первичная symbol-проверка выявила, что probe object удалялся linker-ом; добавлен вызываемый Android anchor, после чего проверка прошла.

### Ограничения и следующий шаг

Ruby archives по-прежнему не собраны из-за отсутствия POSIX/WSL2 host prerequisites. mkxp-z/RGSS loop не связан, `engineLinked=false`; устройство и игры не тестировались, запуск игр не заявляется. OpenSSL/HTTPS не включены. Следующий шаг — закрепить Theora и проверить лицензии полного audio graph перед slice Ogg→Vorbis→SDL_sound/OpenAL либо выполнить ограниченный libjpeg-turbo→SDL2_image slice после фиксации точного набора codecs. Ruby pipeline при первой доступности POSIX host остаётся обязательным параллельным шагом.

---

## 2026-08-09 — аудит C++/NDK MKXP и исправление реальной native сборки

### Проверка соответствия цели

Проверен новый `runtime-mkxp` вместе с `progress.md`, `DEVELOPMENT_LOG.md`, source provenance и upstream mkxp-z tree. C++/Android NDK — правильный технический слой для будущего mkxp-z/Ruby/RGSS, SDL rendering/audio и ABI-specific native code; Kotlin/Binder не может заменить этот engine layer. При этом текущий `mkxp_engine_adapter` остаётся bootstrap boundary, а не реализацией реального MKXP: `engineLinked=false`, Ruby и mkxp-z loop не подключены, поэтому запуск игры не заявляется.

### Найденные и исправленные ошибки

Первый повторный NDK build опроверг старую запись об успешной сборке: `native_dependency_probe.cpp` вызывал `Sound_GetLinkedVersion()` как возвращающий pointer, хотя SDL_sound 2.0.4 требует `Sound_Version*`; также использовался несуществующий `ALC_VERSION` вместо API OpenAL Soft. Исправлено на `Sound_GetLinkedVersion(&sound)` и `alcGetIntegerv(nullptr, ALC_MAJOR_VERSION, ...)`.

Дополнительно native adapter теперь явно ограничивает launch arguments до 128, отвергает unsupported encoding и принимает ровно `UTF-8`, `WINDOWS-1252` или `SHIFT_JIS`, как Kotlin launch-plan parser. Host CTest покрывает invalid count и unsupported encoding. Native verifier теперь не только запрещает случайную shared linkage для SDL/font slices, но и требует `libopenal.so`, который намеренно остаётся отдельной LGPL shared library.

Проверка также нашла архитектурное расхождение: pinned mkxp-z upstream использует Meson, но CMake guard ожидал `CMakeLists.txt`. Guard исправлен на `meson.build` и `src/main.cpp`; он всё ещё fail-closed останавливает попытку случайно объявить engine integrated до ручной Android adaptation его полного graph.

### Подтверждённый результат

```text
python tools/validate_third_party.py
cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests
cmake --build build/mkxp-adapter-tests --config Debug
ctest --test-dir build/mkxp-adapter-tests -C Debug --output-on-failure
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
python tools/verify_mkxp_native.py --readelf <NDK llvm-readelf>
```

Все команды завершились успешно: host CTest 1/1, Gradle/NDK build для `arm64-v8a` и `x86_64`, provenance и native verifier. ELF verifier подтвердил 16 KiB `LOAD` alignment, статическую linkage dependency slices и требуемый `libopenal.so`.

### Синхронизация состояния и следующий шаг

`third_party/components.toml` и integration documentation приведены к фактической CMake graph: SDL2, PhysicsFS, FreeType, HarfBuzz, SDL2_ttf, Ogg, Vorbis, Theora, SDL_sound и OpenAL Soft уже являются проверенным dependency slice. Это не означает, что игры уже используют audio/fonts: настоящий mkxp-z/Ruby engine ещё не вызывает эти библиотеки.

WSL2 Ubuntu доступен и Linux NDK path виден, но host prerequisites `autoconf`, `bison` и Ruby отсутствуют; попытка установить их через apt в этом окружении не завершилась за отведённое время. Поэтому следующий P0 блок остаётся прежним: получить POSIX prerequisites, собрать и верифицировать оба Ruby static archive, затем вручную адаптировать pinned mkxp-z Meson source graph и RGSS entry point к существующему CMake/JNI adapter без преждевременного включения `ANDROID_PORT_MKXP_ENGINE_LINKED`.

---

## 2026-08-10 — Ruby MRI linkage и SDL Android lifecycle boundary

### Переход к Ruby/NDK и фактическая cross-build

В WSL2 Ubuntu установлены обязательные POSIX host tools, а официальный Linux NDK r28c `28.2.13676358` размещён вне репозитория. Preflight закреплённого Ruby MRI 3.1.7 прошёл, после чего source-only pipeline реально cross-build-ил static archives для `arm64-v8a` и `x86_64` с API 29.

Первая сборка обнаружила два дефекта собственных build helpers, которые не были видны при Windows preflight: Ruby `configure` отвергал относительный `--prefix`, а staging копировал неверные header paths и фактически не сохранял public headers. `tools/build_ruby_android.py` теперь нормализует filesystem arguments до абсолютных путей, переносит полный public include closure и ABI-generated `ruby/config.h`, а manifest содержит отдельный digest дерева headers. `tools/verify_ruby_android.py` проверяет наличие и SHA-256 этого дерева вместе с revision/license/archive/ELF/symbol контрактом.

Обе чисто пересобранные staging-папки прошли verifier. CMake fail-closed проверяет component, точный revision, ABI, NDK revision, API 29, имя archive, headers root, SHA-256 и обязательные license/header files. `ruby_mri` связан с `mkxp_engine_adapter`, а anchor удерживает `ruby_init`, `ruby_options` и `ruby_cleanup` в финальной shared library без преждевременного запуска VM.

### Переход к SDL Activity/surface/input lifecycle

После Ruby следующим архитектурным блокером стал не очередной codec, а отсутствие Android render/input lifecycle: runtime Activity запускала native boundary из generic executor и не имела SDL surface/input path, тогда как pinned mkxp-z ожидает SDL window/event loop. Runtime Activity переведена на pinned upstream `SDLActivity`; Java sources подключаются напрямую из verified ignored SDL2 checkout через AGP variant source API. SDL управляет surface, pause/resume, touch, keyboard и controllers в изолированном runtime process.

`libmkxp_runtime.so` теперь удерживает SDL Android JNI bridge из static archive и экспортирует `AndroidPortMkxpMain`. Activity передаёт game root, RGSS generation, encoding и весь runtime argument vector; JNI boundary также исправлена так, чтобы переносить содержимое аргументов, а не только их count. C++ adapter ограничивает до 128 непустых аргументов длиной не более 4096 байт. Exit status SDL thread сохраняется атомарно и возвращается в Binder session lifecycle.

Первый Gradle configure обнаружил AGP 9.3 `AndroidLibrarySourceSet` cast incompatibility для старого `sourceSets.getByName(...).java.srcDir(...)`. Подключение pinned Java tree переведено на `androidComponents.onVariants { variant.sources.java.addStaticSourceDirectory(...) }`, после чего Java/Kotlin и обе NDK ABI собрались успешно.

### Подтверждённый результат

```text
python3 tools/validate_third_party.py
python3 tools/build_ruby_android.py --check-only --ndk <Linux NDK r28c>
python3 tools/build_ruby_android.py --ndk <Linux NDK r28c> --abi arm64-v8a
python3 tools/build_ruby_android.py --ndk <Linux NDK r28c> --abi x86_64
python3 tools/verify_ruby_android.py --readelf <llvm-readelf> --nm <llvm-nm>
cmake -S runtime-mkxp/src/test/cpp -B build/mkxp-adapter-tests
cmake --build build/mkxp-adapter-tests --config Debug
ctest --test-dir build/mkxp-adapter-tests -C Debug --output-on-failure
gradlew.bat :runtime-mkxp:testDebugUnitTest :runtime-mkxp:assembleDebug :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
python3 tools/verify_mkxp_native.py --readelf <Linux NDK llvm-readelf>
```

Provenance и Ruby verifiers успешны; host CTest 1/1; Gradle/NDK build успешен для `arm64-v8a` и `x86_64`; final ELF verifier подтвердил Ruby embedding symbols, SDL Activity JNI symbols, `AndroidPortMkxpMain`, требуемую linkage и 16 KiB `LOAD` alignment.

### Ограничения и следующий P0 шаг

`engineLinked=false` намеренно сохранён. Ruby VM не инициализируется, а настоящий mkxp-z/RGSS loop ещё не вызывает dependency graph. Physical Android device и игры не тестировались, поэтому запуск игры не заявляется. Следующий блок — закрепить и интегрировать оставшиеся image/encoding зависимости (в частности SDL2_image codec subset и uchardet/pixman по фактическому upstream graph), перенести mkxp-z sources в Android CMake target и реализовать реальный `EngineAdapter::Run`. Capability можно включить только после этого и device smoke-test.

---

## 2026-08-10 — GNU libiconv, реальный mkxp-z target и Ruby static extensions

### Завершение dependency graph

Pinned GNU libiconv 1.19 и libcharset cross-built из исходников для `arm64-v8a` и `x86_64`. Builder разделяет host-generated и target-generated части Autotools, staging manifest фиксирует revision, NDK/API, архивы и SHA-256 каждого public header, а отдельный verifier проверяет provenance, ABI и symbols. CMake принимает только совпадающие manifests и удерживает `iconv_open`, `iconv`, `iconv_close` и `locale_charset` в итоговом ELF. Вместе с ранее добавленными SDL2_image, pixman и uchardet это закрыло недостающий image/encoding slice.

### Настоящий mkxp-z/RGSS loop

Добавлен Android CMake target для pinned mkxp-z 2.4.2 revision `826929eeb3ebc4b887c011604919217a790770f4`. Source list повторяет проверенный upstream Meson graph и включает engine, MRI RGSS bindings и MiniFFI. CMake-only generator встраивает icon, controller database, Liberation font и non-HTTPS shaders без зависимости Android configure от host Python. Target использует GLES2; HTTPS/OpenSSL и Steamworks остаются отключены.

`EngineAdapter::Run` теперь устанавливает `SRCDIR`, формирует полный `argv`, вызывает реальный `SDL_main` и возвращает exit status. Android capability переключён на `engineLinked=true`. Финальный ELF verifier требует `SDL_main`, `rgssThreadFun`, `mriBindingExecute` и `SharedState::initInstance`, поэтому bootstrap без engine больше не может пройти проверку.

### Ruby extension closure

Аудит обнаружил, что исходный `libruby-static.a` содержал embedding API, но не `Init_zlib`: одного `--with-static-linked-ext` недостаточно для target archive. Ruby builder теперь выполняет `exts`, извлекает точные `EXTOBJS`/`ENCOBJS` из generated Makefiles и объединяет их LLVM ar в `libruby-extensions.a`. Стабильный logical configure prefix устраняет ошибки путей с пробелами; `--finalize-existing` позволяет безопасно завершить staging уже полностью собранного persistent build.

Обе ABI содержат `Init_ext`, `Init_zlib`, `Init_encdb` и `Init_transdb`. CMake проверяет отдельный extension digest и связывает архив через `--whole-archive`, чтобы пустой Ruby stub не перехватил инициализацию. `fiddle` и `readline` не включены из-за отсутствующих target dependencies; mkxp использует собственный MiniFFI и не требует readline.

### Проверенный результат и следующий gate

Успешно пройдены Ruby/libiconv provenance, digest, object ABI и symbol verifiers; host CTest 1/1; Gradle `:runtime-mkxp:testDebugUnitTest`, `:runtime-mkxp:assembleDebug`, `:app:compileDebugKotlin`, `:app:assembleDebug`; NDK build для обеих ABI; final ELF static/shared linkage и 16 KiB alignment verification. `libmkxp_runtime.so` действительно содержит mkxp-z/RGSS и Ruby extension symbols. Новый `tools/verify_mkxp_apk.py` подтверждает, что полный APK содержит несжатые `libmkxp_runtime.so`/`libopenal.so` обеих ABI, закрытые MKXP Activity/service в процессе `:mkxp_runtime` и проходит `zipalign -P 16`.

Физическое Android-устройство и реальные RGSS-игры ещё не проверялись. Следующий P0 gate — Binder → SDL → mkxp-z device smoke-test для законно предоставленных RGSS1/2/3 игр, затем исправление runtime behavior, RTP/options/diagnostics и LonaRPG-specific compatibility.

### Дополнительная hardening-итерация

Статический launch audit нашёл race при `requestStop` → `destroySession`: materialized game tree мог удаляться до того, как `SDLActivity.onDestroy()` присоединит и завершит native thread. Cleanup теперь откладывается до `detached()` после SDL join; не запущенные сессии очищаются сразу. Добавлен `MkxpRuntimeLaunchGate`, потому что SDLActivity хранит process-wide state и параллельные native loops небезопасны; второй launch получает `runtime-busy`.

Ненулевой `EngineStatus` теперь передаётся как `FAILED` с диагностикой `native-engine-exit`, а detach не превращает failure обратно в `STOPPED`. Для recipe `runtimeOptions` добавлен типизированный allowlist JSON overlay: булевы/целые/числовые/строковые/массивные параметры сериализуются в `.android-port-mkxp.json`, а downstream CMake hook объединяет его поверх исходного JSON5 без изменения pinned checkout. `encoding` остаётся launch-plan полем и не дублируется в конфиге; неизвестные параметры и небезопасные пути отклоняются fail-closed.

После изменений успешно прошли `:runtime-mkxp:testDebugUnitTest`, CMake build для обеих ABI и APK verifier; физического устройства/эмулятора в окружении нет.

---

## 2026-08-10 — атомарные MKXP saves и terminal lifecycle после SDL join

### Постоянные saves поверх временной game copy

До этого MKXP запускался из `filesDir/mkxp-sessions/<sessionId>/game`, а `destroySession` удалял всё дерево. Отдельного переноса RGSS save-файлов не было, поэтому относительные `Save*.rxdata`, `Save*.rvdata`, `Save*.rvdata2` могли исчезнуть вместе с сессией; опубликованный по умолчанию путь `Save` не покрывал стандартные root slots.

Добавлен чистый bounded-слой `MkxpSavePersistence`. Его active namespace разделён по проверенным `gameId` и `FingerprintComputer.contentVersionId(fingerprint)`, поэтому разные сборки не перезаписывают друг друга. До `READY` постоянные saves накладываются на свежую materialized copy. После завершения native lifecycle в staging копируются только generation-specific root slots и каталог `Save` либо точные `compatibilityOverlay.savePaths`; затем весь namespace заменяется через staging/backup с rollback при ошибке. Исходный managed import остаётся read-only и никогда не загрязняется изменёнными assets.

Операции ограничены количеством файлов/каталогов, общим и одиночным размером и глубиной. Traversal, неканонические/зарезервированные пути, symlinks, special files, case collisions и изменение размера во время копирования отклоняются fail-closed. Перекрывающиеся recipe directories дедуплицируются. Пустая новая выборка атомарно удаляет ранее удалённые слоты из active namespace. Save-location callbacks теперь различают точные `FILE`/`DIRECTORY` пути и добавляют обнаруженные стандартные root slots.

### Lifecycle и защита от потери данных

`STOPPED`, освобождение process-wide launch gate и удаление workspace теперь происходят только после `SDLActivity.onDestroy()`/native join и завершения save publication. Stop-before-Activity-attach больше не удаляет workspace: pending Activity получает валидный launch context, сразу завершает lifecycle и проходит ту же финализацию. Ненулевой native exit сохраняет `FAILED` и не стирается последующим destroy. Если атомарная публикация saves не удалась, сессия получает `save-persist-failed`, а workspace намеренно остаётся в `mkxp-sessions/<sessionId>` как recovery copy вместо удаления единственных новых данных. Executor сервиса не останавливается, пока все зарегистрированные сессии не завершили cleanup/finalization.

Отдельно исправлена wire-state гонка: native `exitCode` раньше записывался перед callback `STOPPING`, хотя protocol v1 разрешает его только в `STOPPED`/`FAILED`. Bundle encoder отклонял промежуточный snapshot, после чего launcher мог увидеть запрещённый скачок `RUNNING → STOPPED`. Теперь код хранится как pending и вычисляется для snapshot только в terminal state; чистый unit test проверяет это для всех состояний.

### Проверка

Успешно выполнены:

```text
gradlew.bat :runtime-mkxp:testDebugUnitTest --no-daemon --no-configuration-cache --console=plain
gradlew.bat :runtime-mkxp:assembleDebug :app:assembleDebug --no-daemon --no-configuration-cache --console=plain
python tools/verify_mkxp_apk.py --apk app/build/outputs/apk/debug/app-debug.apk --aapt2 <aapt2> --zipalign <zipalign>
```

Unit tests покрывают RGSS1/2/3 policy, exact file/directory recipe paths, overlapping paths, удаление слотов, bounded failed publish rollback и build isolation. Полная сборка повторно сконфигурировала/собрала CMake targets обеих ABI; APK verifier подтвердил закрытые MKXP components, несжатые `libmkxp_runtime.so`/`libopenal.so` и 16 KiB zip alignment. Фактическая запись/восстановление save на Android остаётся частью ближайшего device smoke-test: подключённого устройства или установленного emulator по-прежнему нет.

---

## 2026-08-11 — переносимые MKXP snapshots, SAF round-trip и launcher action

### Общий save archive поверх active namespace

`TransactionalSaveStore` расширен canonical binary archive v1. Экспорт сначала проверяет immutable snapshot, затем записывает exact `gameId`/`buildId`, bounded summary, отсортированные относительные пути и содержимое; итоговый tree SHA-256 обязан совпасть с snapshot metadata. Импорт не пишет напрямую в active saves: он потоково проверяет magic/version/identity, file/count/size/depth/path-metadata budgets, canonical order, traversal/drive/backslash, file-vs-directory conflicts, case-colliding segments, trailing bytes и digest, публикует новый immutable snapshot через staging и только затем использует существующий transactional restore.

Malformed, truncated, wrong-build и path-colliding архивы удаляют только import staging и не меняют active namespace. Snapshot/export и restore теперь защищены advisory file lock; `MkxpSavePersistence` использует тот же `mkxp-saves/.active.lock` из отдельного `:mkxp_runtime` процесса, поэтому launcher import/export не пересекается с runtime prepare/final save publication.

### Android UI и запуск built-in MKXP

Добавлен `MkxpRuntimeSaveStore`, связывающий runtime layout `filesDir/mkxp-saves/active` с snapshot root и SAF streams. Карточка подготовленной RPG Maker XP/VX/VX Ace игры теперь показывает отдельные `Run in MKXP runtime`, export и import actions; ранее built-in MKXP route не попадал ни в Web, ни во внешний-runtime branch и фактически не имел кнопки запуска. Экспорт создаёт `.apmksave` только при наличии хотя бы одного завершённого save file. Импорт принимает только archive текущей fingerprint-сборки, создаёт snapshot и восстанавливает его; операция отклоняется, пока сессия этой игры активна. Регистрация active session перенесена с UI callback на worker до запуска следующей serial save-задачи, что закрывает окно import-vs-launch.

### Проверка

Успешно выполнены:

```text
gradlew.bat -PskipAndroid :core:saves:test --no-daemon --no-configuration-cache --console=plain
gradlew.bat :core:saves:test :runtime-mkxp:testDebugUnitTest :app:compileDebugKotlin --no-daemon --no-configuration-cache --console=plain
gradlew.bat :app:assembleDebug --no-daemon --no-configuration-cache --console=plain
python tools/verify_mkxp_apk.py --apk app/build/outputs/apk/debug/app-debug.apk --aapt2 <aapt2> --zipalign <zipalign>
```

Core tests покрывают archive round-trip/restore, wrong-build identity, traversal, directory case collision, trailing corruption и сохранность текущих active data при отказе. Runtime tests и Compose compilation успешны; полный APK повторно собрал обе ABI и прошёл MKXP component/16 KiB packaging verifier. Device SAF и реальный RGSS save/load round-trip пока не проверены из-за отсутствующего устройства/эмулятора.

---

## 2026-08-11 — детерминированный RGSS1/2/3 connected-device gate

### Свободные synthetic fixtures и detector entry point

Добавлен `tools/create_rgss_smoke_fixtures.py`, который без установленного host Ruby воспроизводимо кодирует минимальный Ruby Marshal 4.8 archive формата `[[id, name, Zlib.deflate(script)]]`. Для XP/VX/VX Ace создаются соответствующие `Game.ini`, `Scripts.rxdata`/`rvdata`/`rvdata2`, короткий PCM WAV, root-layout ZIP и manifest с SHA-256. Fixtures не содержат RPG Maker runtime DLL, RTP или коммерческих assets. Встроенный строгий parser повторно проверяет Marshal/zlib, ZIP paths/content, WAV metadata и детерминированность; Python tests также сверяют packaged androidTest assets с генератором.

RGSS detector больше не требует нерелевантный для mkxp Windows player: если `.exe` отсутствует, canonical entry point становится `Game.ini`, а при его отсутствии — scripts archive. Отдельный JVM test фиксирует запуск source-like RGSS3 layout без `.exe`.

### Android instrumentation gate

`MkxpRgssDeviceSmokeTest` использует production `RuntimeSessionLauncher`, read-only `GameContentProvider`, Binder service и настоящий SDL/mkxp-z runtime. Для каждого поколения тест устанавливает bounded managed payload, запускает одну fingerprint-сборку два раза и требует:

- callback states `PREPARING`, `READY`, `RUNNING`, `STOPPING`, `STOPPED` и exit code `0`;
- зелёный кадр первого запуска и синий кадр второго через `UiAutomation` screenshot;
- успешный вызов RGSS Audio API с synthetic WAV без engine failure;
- публикацию `Save01.*` с `run=1`, восстановление перед повторным запуском и итоговый `run=2`;
- writable save-location callback и очистку только UUID-scoped test directories.

Инструкция и точная команда находятся в `runtime-mkxp/docs/DEVICE_SMOKE_TEST.md`. Успешно прошли 5 Python generator tests, `:core:detection:test`, полная `:app:assembleDebug` и `:app:assembleDebugAndroidTest`; основной APK повторно прошёл MKXP component/ABI/16 KiB verifier, а test APK содержит все четыре ожидаемых fixture assets. `adb devices -l` не показывает устройств, поэтому `connectedDebugAndroidTest` ещё не запускался и фактическая Android compatibility не заявляется.

---

## 2026-08-11 — exact-fingerprint LonaRPG adapter и audited RGSS shim layer

Пассивно исследована локальная пользовательская LonaRPG/RGSS3 сборка `LonaRPGRUS Edition v0.8.8.3.2`; игровые файлы и код в репозиторий не копировались. Зафиксированы два стабильных fingerprint marker: SHA-256 `Data/Scripts.rvdata2` и `Game.ini`. В APK добавлен встроенный рецепт `lona-rpg-rgss3-0.8.8.3.2`, выбирающий реальный runtime ID `mkxp-rgss`, отключающий только Windows F1 hook и перечисляющий 42 обычных save slot, auto/doom save и два изменяемых INI.

Runtime теперь понимает внутренний `androidPortCompatibilityModules`, но принимает только hardcoded module ID и удаляет управляющий ключ до генерации mkxp JSON. Модуль устанавливает в новый зарезервированный session path pinned CC0 `win32_wrap.rb`/`kgl2_wrap.rb` и три APK-owned audited scripts. Tolerant Win32 errors выключены; разрешены только вызовы, фактически нужные исследованной сборке. Неизвестная DLL отклоняется при construction, включая optional palette optimization, что активирует существующий pure-Ruby fallback. Ранний MiniFFI alias `Call`, используемый clipboard-скриптом Lona, заменён динамической передачей в уже обёрнутый `call`, поэтому он не обходит allowlist. Postload восстанавливает native Bitmap constructor и заменяет 32-bit pointer/RtlMoveMemory доступ на mkxp-z `raw_data`/`raw_data=`/`to_file` с RGSS BGRA ↔ mkxp-z RGBA преобразованием. Recipe не может передать произвольный Ruby payload.

Добавлен четвёртый public-domain RGSS3 fixture: внутри `rgss_main` он проверяет strict unknown binding rejection, lowercase/capitalized allowlisted user32 dispatch, deterministic XInput-unavailable buffer, KGL2 version и Bitmap raw-data round trip, после чего проходит тот же render/lifecycle/save-restore сценарий. Отдельный host Ruby contract загружает реальные pinned/local scripts в том же порядке; native verifiers теперь требуют `Init_objspace`, необходимый KGL2 bridge. Успешны 6 Python tests, runtime/app unit tests, Ruby 3.3 contract, `assembleDebug`, `assembleDebugAndroidTest` и APK ABI/16 KiB verifier. `adb devices -l` по-прежнему пуст; ни compatibility fixture, ни реальная LonaRPG на Android ещё не запускались, поэтому совместимость не заявляется.

---

## 2026-08-11 — MKXP input/lifecycle, bundled RTP и явная script encoding

Device fixture protocol поднят до v2. Каждый RGSS1/2/3 запуск сначала показывает amber waiting frame, затем runtime Activity реально покрывается отдельной launcher Activity и обязана опубликовать `PAUSED → RUNNING`. Только после Android `KEYCODE_ENTER`, замеченного как RGSS `Input.trigger?(Input::C)`, fixture продолжает работу и записывает `input=confirmed` в save. Это превращает input/lifecycle из предполагаемой возможности SDLActivity в измеряемый connected gate.

Исправлен разбор стандартных `Game.ini` ключей `RTP1/RTP2/RTP3`. Логические имена ограничены одним безопасным сегментом и могут разрешаться только в `RTP/<name>` внутри materialized пользовательского payload; resolved/missing значения попадают в bounded diagnostic. Synthetic RTP содержит генерируемый PNG, который скрипт загружает только через asset search path. Отсутствующий внешний RTP не отклоняет self-contained игру автоматически.

Обнаружено, что launch encoding ранее валидировался JNI-границей, но не влиял на MRI eval. Добавлен второй exact-pattern CMake patch pinned mkxp-z: decompressed script bytes преобразуются в UTF-8 через уже встроенный libiconv, а `EngineAdapter` устанавливает и гарантированно очищает `ANDROID_PORT_RGSS_ENCODING`. Fixture RGSS1 теперь содержит Windows-1252 `Café`, RGSS2/3 — UTF-8 `Порт`; все вызывают `text_size/draw_text`, RTP PNG и audio. Успешны 8 Python tests, runtime unit tests, обе ABI native-сборки, основной/test APK и обновлённые native/APK verifiers. Фактическое исполнение остаётся pending: `adb devices -l` пуст.

---

## 2026-08-12 — Windows fallback baseline, source-built Box64 и dormant Binder boundary

### Закреплённые источники и лицензии

В `third_party/components.toml` добавлены три точных исходных baseline: Winlator 11.1.0 (`6b829aaea5ba5b264364c7cc060c3a7b2ac83771`) только как архитектурный reference, Box64 0.4.5-1 (`e99ca51299ec897e6a96da6d00983d90406a836f`) и Wine 11.0 (`db11d0fe6a169c457e23d007e20404643d067aa8`). Source-only checkout каждого компонента получен в ignored cache и проверен вместе с license file. Для Wine первоначально обнаружено отличие annotated-tag object от dereferenced commit; pipeline остановился fail closed, после чего manifest исправлен на фактический commit.

### Воспроизводимая Android ARM64 сборка Box64

Добавлены `tools/build_box64_android.py`, `tools/verify_box64_android.py`, fail-closed CMake helper для upstream Git-head generation и два host unit-теста точного patch pattern. Build экспортирует закреплённое Git-дерево, не меняя checkout, заменяет только две POSIX-only generator команды, использует NDK r28c/API 29, ARM64 dynarec, `CI=ON`, отключённый Box32 и strip. Итоговый ignored artifact имеет SHA-256 `5ee4fff757594233670a7e2ac341f93ee2c4874bc6d711f365ee876c3e2f5428`; verifier подтвердил ELF64 AArch64, PIE, только разрешённые Android shared dependencies, отсутствие debug sections и `LOAD Align 0x4000`.

### APK и runtime boundary

Новый `runtime-wine` module содержит non-exported Binder service в отдельном `:wine_runtime` процессе, строгий будущий `bundle.inventory` verifier и проверку installed `libbox64.so` по build-time digest. Gradle пакует точные staged bytes как `lib/arm64-v8a/libbox64.so` и точный MIT license asset. Для извлечения executable в `nativeLibraryDir` включён legacy native packaging; оба APK verifier теперь требуют эту фактическую политику и сохраняют проверку 16 KiB alignment.

Сервис намеренно отсутствует в `BuiltinRuntimeRegistry` и возвращает `runtime-scaffold-only`: Box64 ещё не исполнялся, Wine/rootfs/X/display/graphics/audio/input/prefixes/saves/process supervision отсутствуют. Это проверенный translation-layer artifact и граница будущего runtime, а не поддержка Windows-игр.

Успешны: source/provenance acquisition; 2 Python build-adaptation tests; 7 inventory tests и 3 packaged-verifier tests; Box64 source build/ELF verifier; `:runtime-wine:testDebugUnitTest :app:assembleDebug` (128 tasks); точные Wine/MKXP APK verifiers и `zipalign -P 16`. Следующая доступная host-задача — source-build и полный per-file inventory минимального Wine x86_64 userspace. MKXP connected gate и реальная LonaRPG остаются первым device-dependent checkpoint.

---

## 2026-08-17 — Headless Wine 11.0 x86_64/Bionic bundle

### Раздельные Android и PE toolchains

Wine 11.0 экспортирован из точного commit `db11d0fe6a169c457e23d007e20404643d067aa8` в WSL ext4. Host generators собраны отдельно. Unix-часть настроена как `x86_64-linux-android` для API 29 и NDK r28c; `_GNU_SOURCE` и pre-include `strings.h` закрывают Bionic declaration gap без изменения source tree. NDK Clang 19 воспроизводимо падал в X86 Assembly Printer на Wine PE inline assembly, поэтому PE-часть переведена на официальный pinned llvm-mingw 20260616/LLVM 22.1.8 (archive SHA-256 `534b92e067b22a6b4441f48ae9240a3341b17825d04d577eab0cf85c44b4deda`). `wineandroid.drv` из этого Wine tag имеет несовместимые объявления с текущим user-driver ABI и отключён вместе с graphics/audio/font/media integrations; baseline намеренно headless.

### Нормализованный bundle и verifier

Добавлены `tools/build_wine_android.py`, `tools/verify_wine_android.py` и четыре unit-теста build/inventory/PE contract. Build экспортирует exact tree, проверяет Wine/Box64/NDK/llvm-mingw/flex pins, умеет выполнить полную сборку либо безопасно нормализовать уже завершённый exact build, strip-ит все ELF и атомарно публикует ignored staging. Bundle layout сохраняет относительные Wine `bin/lib/share` пути, не содержит symlinks или man/build output и включает exact Wine/Box64 licenses.

Полный verifier успешен: 877 payload-файлов, 569,410,004 байта, 757 PE32+ x86_64, 30 stripped Android ELF; обязательные `box64`, `wine64`, `wineserver`, `ntdll.dll`, `kernel32.dll`, `cmd.exe`, `wineboot.exe`, все SHA-256, PIE/interpreter, разрешённые Bionic/internal dependencies и `LOAD Align >= 0x4000` подтверждены. `bundle.inventory` SHA-256 — `5d045bf1b698a4fa5320175dfc042f06910d89a8da7ee3af35eee1f006a343ec`. Host unit-тесты 4/4 и third-party validator также успешны.

На момент этого подэтапа это ещё не было device execution evidence: bundle не был упакован в подписываемый runtime package, установлен в APK-private storage или запущен через Box64. Следующий раздел фиксирует последующую реализацию atomic installer/extractor и headless `Box64 → Wine → cmd.exe` gate.

## 2026-08-17 — Atomic Wine artifact activation and headless device gate

Следующий host-checkpoint закрыт. `tools/package_wine_bundle.py` проверяет полный stage по `bundle.inventory` и создаёт deterministic ZIP: inventory идёт первым, payload — строго в объявленном порядке, timestamp/modes фиксированы, symlink/path/case collision/tree/hash/size нарушения отклоняются, существующий output никогда не перезаписывается. Текущий ignored artifact содержит 877 файлов, сжат до 174,360,324 байт и имеет SHA-256 `f95ebd2eab3442f302917eca3f55a650bfabf4034f0ef6b50df81f067fc8f448`; повторное streaming-чтение архива успешно.

В `runtime-wine` добавлен bounded `WineBundleArchiveInstaller`. Он принимает только внутренний artifact, уже прошедший внешнюю `.aprt` signature/hash verification, требует `bundle.inventory` первой записью, не материализует symlinks, ограничивает entries/file/total bytes, отклоняет traversal, duplicate и case-colliding paths, распаковывает в новый private staging, повторно запускает полный bundle verifier, materialize-ит `0644/0755` и лишь затем атомарно заменяет active bundle. Invalid replacement сохраняет предыдущий проверенный bundle. `WineRuntimeProvisioner` дополнительно связывает artifact с точными `runtimeId`, version, kind, ABI и built-in service; `RuntimePackageManager` вызывает его только для доверенного `wine-box64` и UI отдельно показывает activation failure.

Реализован фиксированный private smoke plan, который не принимает путь к игре: APK-extracted ARM64 Box64 запускает x86_64/Bionic `wine64`, тот открывает bundled `cmd.exe /c exit /b 0`. Для сессии задаются отдельные `HOME`, `WINEPREFIX`, `TMPDIR`, Wine/Box64 lookup paths; global `LD_LIBRARY_PATH` намеренно не подменяется. Executor непрерывно дренирует, но ограниченно сохраняет diagnostics, имеет timeout/forced termination и после любого запущенного Wine вызывает через Box64 `wineserver -k`. Dormant Binder prepare теперь подтверждает readiness этого плана, но завершает с `headless-device-gate-required` и не рекламирует runtime.

Explicit `app` instrumentation gate работает в том же application storage, куда launcher активирует подписанный artifact, и запускается только с аргументом `runWineHeadlessSmoke=true`; обычные connected runs его skip-ят. Gate теперь использует production `RuntimeSessionLauncher → Binder → :wine_runtime`, exact internal probe/overlay contract, состояния `PREPARING → READY → RUNNING → STOPPING → STOPPED`, terminal exit code и cancellable single-execution lease. Любые обычные Windows probes по-прежнему получают unsupported.

Устранена межпроцессная гонка provision/verify/execute: installer и service используют постоянный `.bundle.lock`; preflight status кэшируется только по digest inventory generation, а перед каждым исполнением весь bundle повторно проверяется под lock, который удерживается до `wineserver` cleanup. Добавлен `WinePrefixManager`: отдельные persistent namespace по `gameId + fingerprint`, atomic identity metadata, реальные `home/prefix/tmp/logs` каталоги и cross-process non-reentrant lease; concurrent launch того же build отклоняется, другой fingerprint получает отдельный prefix, corrupted identity не перезаписывается.

Успешны 33 `runtime-wine` JVM-теста, 4 Python packager-теста, app build и компиляция production Binder instrumentation gate. Физического Android/эмулятора по-прежнему нет, поэтому Box64/Wine не исполнялись и успешный Windows/game launch не заявляется. Следующая точка — реальный ARM64 Binder gate/log, затем read-only game-content materialization и подключение persistent prefix к общему игровому process supervisor; graphics/audio/input остаются отдельным этапом.

## 2026-08-17 — Wine game-content workspace и закрытый process supervisor

`WineContentMaterializer` добавил атомарное bounded-копирование paged `content://` дерева в private storage: проверяются depth/entries/file/total bytes, unsafe names, traversal, duplicates и Windows case collisions, declared/actual size race; recipe `disabledPluginPaths` применяются до рекурсии, а ошибка не публикует частичный destination. Production Binder diagnostic gate теперь действительно проходит через `GameContentProvider`, но принимает только один файл до 64 KiB, не исполняет его и удаляет ephemeral tree при destroy.

Для будущей обычной игры `WineGameWorkspaceManager` атомарно резервирует session, объединяет материализованный payload с persistent `gameId + fingerprint` prefix lease, требует x86_64 PE с Windows GUI/console subsystem и удаляет failed/closed workspace без удаления prefix. `WineGameLaunchPlanner` строит только shell-free `Box64 -> wine64 -> selected PE` argv и private environment. `WineGameProcessSupervisor` ограничивает logs, очищает inherited Wine/Box64/loader variables, поддерживает interruption/forced termination и обязательный `wineserver -k`; production defaults не запускают процесс без подтверждённых headless gate, display, audio, input и сетевой политики. Normal Wine routing остаётся закрытым.

Проверены 54/54 `runtime-wine` JVM-теста, app unit tests, debug APK и Android-test APK (`167 actionable tasks`, build successful). Устройства/эмулятора нет, поэтому это не execution evidence. Следующий device gate — explicit ARM64 Binder smoke; следующий host-native этап — отдельно pinned/licensed/verifiable display/graphics/audio/input stack.

## 2026-08-17 — Exact Wine graphics profile sources and ARM64 Surface/Vulkan probe

The first display/graphics/audio/input profile is now defined independently of the existing headless Wine bundle. Exact Winlator app/Vortek/Gladio gitlinks plus DXVK 2.6.1 and alsa-lib 1.2.13 were acquired source-only at immutable commits. `tools/audit_wine_profile_sources.py` checks manifest drift, superproject gitlinks, checkout heads, licenses and the reviewed X/Vortek/AServer seams. No upstream binary archive was imported.

Added the project-owned `libwine_display_probe.so`, a non-exported diagnostic Activity and a guarded device test. The ARM64 JNI code takes a real Android `Surface`, dynamically gates system Vulkan 1.3, creates an Android Vulkan surface, and requires `VK_KHR_swapchain`, a graphics+present queue, formats and present modes. Driver counts are bounded before allocation. The independent verifier passed for ELF64/AArch64, exact JNI export, allowed Android dependencies, stripping, non-executable stack and 16 KiB `LOAD` alignment; both Box64 and the probe are present in the runtime AAR.

The profile capability mapper is deliberately incomplete by default: the Surface/Vulkan result alone cannot set `displayReady` without X lifecycle and DXVK D3D11 frame evidence, and it cannot satisfy audio or input gates. Normal Wine routing remains closed. Verified: 5 focused Python tests, 59/59 Wine JVM tests in 14 suites, ARM64 NDK/AAR build and Android-test compilation/assembly. No device/emulator is attached, so neither connected Wine gate has executed and no Windows-game compatibility is claimed.

## 2026-08-18 — Vortek guest/host source-build и deterministic DXVK

Exact Vortek guest revision `ab7329c4b445a4abd9b9af91b8148e1ca41464fa`
экспортирован без изменения checkout и собран NDK r28c как x86_64/Bionic ICD.
Build-only adaptation заменяет fixed Winlator path на обязательный
`ANDROID_PORT_VORTEK_SOCKET`, явно выбирает guest role, ограничивает SCM_RIGHTS
и fence FD, добавляет CLOEXEC/NOSIGNAL и type-only Xlib shim. Строгий verifier
подтвердил exact inventory/licenses, ELF64 x86-64, два ICD exports, dependency
set `{libc,libdl,liblog,libm}`, stripping и 16 KiB alignment; artifact SHA-256 —
`4e53f284ce9600686f04ab08579071f1a0c177549023117105f1d9afd5d980c4`.

DXVK 2.6.1 и его exact DirectX-Headers/SPIRV-Headers/Vulkan-Headers/
libdisplay-info gitlinks собраны pinned llvm-mingw 20260616. Guarded
libc++22-compatible build-only patch соответствует текущему upstream; PE
timestamps принудительно нулевые. Verifier подтвердил deterministic D3D9,
D3D10Core, D3D11 и DXGI x64 DLLs, exact imports/exports, ASLR/high-entropy/NX,
stripping, hashes, source archives и шесть license files.

Следом exact Winlator app revision
`86b60043afee150b9bd3567d24abe349d8a723c4` экспортирован и весь Vortek host
renderer собран для ARM64/API 29 против Vulkan-Headers 1.3.302. Project wrapper
динамически открывает только system `libvulkan.so`; adrenotools, custom driver и
DT_NEEDED libvulkan отсутствуют. Imported socket/ring boundary hardened,
private AHardwareBuffer native-handle fd path отключён, app cache исправлен.
Линкеру запрещено GC-удалять renderer; итоговый stripped ELF 284,936 байт,
SHA-256 `26d1f59951b09c6970ce2f91758f45d2f98a7fe9863dff139ba60d812107f2d4`,
имеет exact dependency allowlist и 16 KiB LOAD. Экспортируется только Android
Port system-Vulkan probe; context/request JNI остаётся закрыт.

Staged host подключён в `runtime-wine` с build-time manifest/SHA проверкой.
Surface Activity и opt-in device test теперь требуют Surface/Vulkan 1.3 и
Vortek host loader вместе; `WineGraphicsProfileGate` также требует это отдельное
session evidence. Прошли actual host verifier, 5 host Python tests, 61/61 Wine
JVM tests и androidTest Kotlin compilation. Device/emulator отсутствует, поэтому
это build evidence, не исполнение Vortek/DXVK/Wine и не поддержка Mad Island.

## 2026-08-18 — Same-UID diagnostic Vortek context listener

ARM64 Vortek host boundary расширен только для opt-in диагностики. Новый native
listener принимает один Unix client по canonical app-private path, проверяет
`SO_PEERCRED.uid == getuid()`, разрешает один create-context handshake и bounded
extra-data до 64 MiB, а остановка разблокирует `accept/read` через `eventfd`.
Обычный Wine route сервер не вызывает. Java callbacks/options валидируются до
старта; socket удаляется только если остаётся same-UID socket по точному пути.

Одновременно усилены imported seams: ошибки ASharedMemory/ring/thread creation
полностью очищаются, destroy освобождает rings/thread-pool/pending extra-data,
очередь ограничена и запрещает duplicate request IDs, а nested command-buffer
parser проверяет header/size/request code и использует `memcpy` вместо unaligned
loads. Verifier допускает ровно loader `initialize` и diagnostic `start/state/stop`.

Kotlin `WineVortekDiagnosticServer` создаёт короткий уникальный socket внутри
`noBackupFilesDir`, сохраняет JNI field/method names consumer rules и закрывается
вместе с `WineDisplayProbeActivity`. Device gate пока требует только состояние
`LISTENING`; capability model отдельно требует будущий guest context handshake.

Проверки: 5/5 focused Python tests; actual ARM64/Bionic verifier; 64/64
`runtime-wine` JVM tests; app androidTest Kotlin compilation; debug APK assembly.
Canonical `libwine_vortek_host.so` — 290,984 bytes, SHA-256
`9f502a88e51b3c0e257b5abc2b4dd2ad72fe37889102c3e741f4d509322095ea`;
APK entry совпадает побайтово. Listener/context не запускались без Android
device/emulator, поэтому frame/Wine/Mad Island support не заявляется.

## 2026-08-18 — Box64 Vortek guest context fixture

`tools/build_vortek_guest_android.py` теперь вместе с exact x86_64/Bionic ICD
строит project-owned PIE fixture. Он напрямую `dlopen`-ит staged ICD, согласует
ICD interface 3, требует Vulkan 1.3, выполняет create/destroy instance и только
после синхронного завершительного вызова печатает фиксированный marker. Guest
context startup дополнительно проверяет точное число SCM_RIGHTS FD, очищает
частичные context/ring ресурсы и корректно принимает descriptor 0.

Verifier закрепляет исходные и patched hashes и отдельно проверяет fixture:
x86_64 PIE, `/system/bin/linker64`, allowlisted libc/libdl/libm, отсутствие
linked Vulkan/X11/JNI/debug, non-exec stack, stripping и 16 KiB alignment.
Canonical ICD: 352,600 bytes, SHA-256
`59c0bf7064a4c491dc1a886c1bbb71aebe15525dbee33e2e42c3d5f26e5abcda`;
fixture: 6,584 bytes, SHA-256
`1263513cf1e6ad296e5b855b43df854e7679f65e07f339d590ff10169e8df9f0`.

Gradle проверяет manifest и оба digest, затем пакует exact guest files в APK
assets. `WineVortekGuestProbe` проверяет packaged Box64, извлекает assets в
уникальный app-private no-backup каталог, очищает опасные environment variables,
ограничивает выполнение 30 секундами и 64 KiB лога и требует одновременно exit
0, marker и native host state `COMPLETED`. Display device test обновлён на этот
gate. Прошли 5/5 focused Python build/verifier tests, strict actual verifier,
66/66 Wine JVM tests, Android-test compilation и debug APK assembly. Host, ICD и
fixture APK entries совпали со staged bytes. Device/emulator отсутствует, поэтому
fixture/listener/context фактически не исполнялись и normal routing закрыт.
