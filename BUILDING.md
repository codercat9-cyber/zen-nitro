# Сборка ZEN NITRO

## Автоматическая сборка APK

На машине сборки откройте «Собрать Zen Nitro APK» на рабочем столе или запустите
`tools/build-apk.py` из терминала. Нужны Python 3.11+, Go, JDK 17, Android SDK/NDK
и настроенный ключ релиза. Сборщик сверяет стабильные теги sing-box, при
обновлении увеличивает patch-версию приложения и versionCode, проверяет
конфигурации и запускает тесты Android. В папке `../releases/v<версия>/`
появятся восемь проверенных подписанных APK, SHA256.txt и описание релиза.
Повторный запуск ярлыка проверяет контрольные суммы готового комплекта.
Ночной таймер `zen-cores-bot.timer` запускает эту же сборку при выходе
стабильного sing-box. При включённой опции «выкладывать сам» робот проверяет
восемь APK и передаёт их штатному публикатору канала Zen. Обе Android-карточки
Storage Store используют манифест этого канала. После сбоя готовый релиз
остаётся в очереди до успешной публикации. Журнал — `~/build/zen-modules/cores-bot.log`.

### Ночной запуск на релизной машине

Пользовательский таймер systemd запускает `tools/zen-cores.sh auto`. Сначала
робот обрабатывает APK, затем отдельно проверяет облачные модули Xray и
AmneziaWG. Ошибка любого этапа видна в журнале и коде возврата службы.
Для запуска только Android используйте следующие команды из корня проекта.

```bash
tools/build-apk.py --robot             # собрать обновление без публикации
tools/build-apk.py --robot --publish   # обработать очередь и проверить новые теги
```

- В `~/.config/zen-cores.conf` задайте `AUTO_PUBLISH=1` для публикации или
  `AUTO_PUBLISH=0` для сборки без выкладки.
- В окружении службы задайте `SM` с путём к локальному storage-messenger
  и `ZEN_APK_CERT_SHA256` с SHA-256 действующего сертификата (64 hex-цифры).
  Закрытый ключ и `keystore.properties` остаются на машине сборки.
- Нужны Linux с поддержкой `renameat2(RENAME_EXCHANGE)`, Android Build Tools
  34.0.0, работающий канал с предыдущими восемью APK и обе карточки магазина.
  Публикатор `tools/publish-zen.sh` из storage-messenger должен определять
  корень относительно своего пути. Робот запускает его на копии канала,
  сверяет файлы и сохраняет предыдущий выпуск в `backups/zen/`.
- Не удаляйте `build/apk-update.json` и `build/apk-publish.json` при очистке
  сборки. Первый файл фиксирует версию для повтора, второй хранит очередь
  публикации. При сбое устраните причину и повторите команду с `--publish`.
  Повтор не меняет номер выпуска. Таймер должен иметь доступ к диску с копиями.

Автономные тесты запускаются без ключа, телефонов и доступа к серверу.

```bash
python3 -B -m unittest discover -s tools -p 'test_build_apk.py'
```

## Приложение

Нужно: JDK **17+** (проверено на JDK 21), Android SDK (`compileSdk 37.2`, `targetSdk 36`, build-tools 36+/37), Gradle **9.9.4**, AGP **9.5.3** (встроенный Kotlin), Compose BOM `2026.12.00` (`material3:1.5.0`). Для нативной пересборки старых ядер — NDK 25.

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
cp keystore.properties.example keystore.properties   # и вписать свой ключ
./gradlew assembleRelease
```

APK по архитектурам — в `app/build/outputs/apk/release/`.
Без `keystore.properties` релиз собирается неподписанным.

`applicationId` = `com.zen.nitro`, а пакет Kotlin — `com.zen.blaster`:
его менять нельзя, в `libwg*.so` зашиты JNI-имена
`Java_com_zen_blaster_core_AmneziaCore_*`.

## Ядро sing-box (`app/libs/libbox.aar`)

Версия **sing-box** закреплена в `native/sbox/build.sh`. Запуск — через `CommandServer` (см.
`vpn/BoxCore.kt`), конфиг — в формате 1.14 (`core/ConfigBuilder.kt`);
сохранённые конфиги старого вида переводит `core/SingBoxCompat.kt`.

Собираем не штатным `build_libbox`, а напрямую `gomobile bind`: штатный
тянет naive-выход (cronet), которому нужен NDK новее 25-го, а Zen он не
нужен. Заодно выкинуты Tailscale/OpenVPN/OpenConnect/USBIP и лишняя ABI x86.

```bash
native/sbox/build.sh
```

Скрипт сам скачает закреплённую версию sing-box, наложит `native/sbox/zen-noshell.patch`
(отключает удалённую консоль — она одна тянула Tailscale, 210 пакетов),
соберёт `app/libs/libbox.aar` и `build/sing-box-check` для проверки конфигов.

Контракт `PlatformInterface` сверять через
`javap -cp classes.jar io.nekohasekai.libbox.PlatformInterface`.

### Проверка конфигов без телефона

```bash
tools/check-configs.sh          # бинарник берёт из build/sing-box-check
```

Тест `ConfigMatrixTest` собирает конфиги всех протоколов и режимов (плюс
старый сохранённый конфиг 3.4), скрипт прогоняет каждый через `sing-box
check` той же версии. После любой правки ConfigBuilder — обязательно.

### Стенд жизненного цикла ядра

`native/sbox/zenlife/main.go` — то же, что делает `vpn/BoxCore.kt`, но на
ПК и на настоящем libbox: шесть подъёмов подряд с закрытием прошлого ядра
в фоне, журнал через клиент команд, запрос через прокси (curl). Режимы:
`ZL_HANG=1` — прошлое ядро «зависло» и не закрывается; `ZL_UNIQUE=1` —
свой файл кеша на подъём (как в Zen); `ZL_ALL=1` — один подъём с полным
журналом. Положить в `sing-box/cmd/zenlife/`, собрать с тегами из
`native/sbox/build.sh`, запускать с коротким относительным путём базы
(у unix-сокета предел 108 символов): `./zenlife config.json lb`.

## Xray (`libxrayexec.so`)

Обычный исполняемый файл Go, переименованный в `.so`: Android разрешает
запускать бинарники только из `nativeLibraryDir`
(`useLegacyPackaging = true`).

```bash
git clone --depth 1 --branch v26.10.10 https://github.com/XTLS/Xray-core && cd Xray-core
for a in arm64-v8a:arm64: armeabi-v7a:arm:7 x86_64:amd64:; do
  IFS=: read ABI GA GARM <<<"$a"
  CGO_ENABLED=0 GOOS=linux GOARCH=$GA GOARM=$GARM \
    go build -trimpath -buildvcs=false -ldflags="-s -w -buildid=" \
    -o ../zen-nitro/app/src/main/jniLibs/$ABI/libxrayexec.so ./main
done
```

Xray 26.10 требует Go 1.27.

## AmneziaWG (`libwg.so`, `libwg1.so`)

```bash
native/awg/build.sh
```

Сам скачает Go 1.25.12, пропатчит рантайм (таймеры по CLOCK_BOOTTIME — чтобы
рукопожатие не опаздывало после сна телефона) и соберёт оба ядра под три
ABI прямо в `jniLibs`. Версии ядер — в `native/awg/zenwg-*/go.mod`.

## ByeDPI (`libbyedpi.so`)

Взят из ByeByeDPI (romanvht) как есть, JNI-обёртка
`io.github.romanvht.byedpi.core.ByeDpiProxy`.

## Модули ядер (обновление Xray и AmneziaWG без нового APK)

Xray и AmneziaWG можно обновлять у людей отдельно от приложения: Zen качает
**подписанный** модуль под свою архитектуру и грузит его вместо встроенного
ядра (`core/CoreModules.kt`, экран «Настройки → Ядра»). sing-box модулем не
обновляется: его Java-интерфейс меняется между версиями.

- **AmneziaWG** — та же библиотека с нашей JNI-обёрткой, грузится
  `System.load()` в процессе `:awg`.
- **Xray** — собран под Android (`GOOS=android`, PIE). Скачанный файл
  Android 10+ напрямую не исполняет, поэтому Zen запускает
  `/system/bin/linker64 <модуль> run -c …`.
- **Подпись** — ECDSA P-256 над `cores.json` (в нём размер и sha256 каждого
  файла). Открытый ключ зашит в `CoreModules.PUBLIC_KEY`, закрытый —
  `~/.zen-nitro-cores.pem` на машине сборки (в git не кладётся). Сменили
  ключ — нужна новая сборка Zen.
- **Страховка** — встроенные ядра остаются в APK; модуль, трижды не
  поднявшийся по своей вине, Zen выключает сам.

```bash
native/modules/build.sh [тег Xray] [версия amneziawg-go]   # → build/modules/
../storage-messenger/tools/publish-cores.sh                # → наш сервер, /updates/zen/cores/
```

Уровни интерфейса модулей (`api`) и минимальная сборка Zen (`minApp`)
пишутся в манифест; Zen не возьмёт модуль, который ему не по силам.

Ночной таймер `zen-cores-bot.timer` запускает `tools/zen-cores.sh auto`.
После APK он проверяет модули через `tools/cores-bot.sh`. Установка
`AUTO_PUBLISH=1` включает публикацию на сервер после проверок. Задание
GitHub Actions в `.github/workflows/cores.yml` запускается вручную.

С Xray 26.12.22 поля VLESS `settings.vnext` и SOCKS `settings.servers`
заменены плоским объектом `settings`. Уже установленные версии Zen пишут
старый формат. Для таких клиентов `native/modules/xray-go.sh` подключает
через Go overlay один и тот же адаптер JSON при сборке проверочного ядра и
модулей Android. Исходники Xray в рабочей копии остаются неизменными.
Адаптер поддерживает один адрес и одного пользователя VLESS, а для SOCKS
также подключение без пользователя. Неоднозначные списки отклоняются.
Проверки самого Xray применяются после преобразования.

Для проверки без выкладки запустите `tools/cores-bot.sh --force`. Перед
публикацией `tools/verify-modules.py` проверяет подпись открытым ключом из
Android, комплектность, целевые версии Xray и AWG, ELF, размеры и SHA-256.
Повторный запуск с `--publish` также проверяет уже собранный комплект.

### Android 4.1.2

Обычная и stealth-версии 4.1.2 для гейта и Storage Store имеют код 66.
Ядро sing-box осталось на версии 1.14.11. В меню «Надпись сверху» теперь
18 вариантов в шести группах. Для проверки введите текст с кириллицей,
сравните оба готических начертания, нажмите «Готово» и перезапустите
приложение. Выбранный шрифт и размер должны сохраниться. Лицензии
и источники шрифтов включены в APK в каталоге `assets/font-licenses`.

### Android 4.1.1

Выпуск 4.1.1 для гейта и Storage Store имеет код 65. Оба варианта используют
то же ядро sing-box 1.14.11, что и 4.1.0. Надпись в кольце сохраняет размер
и положение при смене статуса. Для проверки переключите подключение
и убедитесь, что длинная строка этапа под кнопкой не смещает кольцо.

### Android 4.1.0

Выпуск 4.1.0 для гейта и Storage Store имеет код 64. Коды 62 и 63 использовались
для предварительных сборок. Обычная и stealth-сборки используют
один сертификат, разные пакеты и общий манифест. Следующий автоматический
выпуск при смене стабильной версии sing-box увеличит номер патча и код на один.

В списке «Мимо туннеля» приложение читает значки через Android PackageManager.
Флаги обозначают предполагаемый регион издателя или пакета. Для неизвестных
приложений используется 🌐. Флаги не влияют на правила маршрутизации.
