# Firma Mobile: аудит main (Astra 6.2 Max)

**2026-12-07 · main@c9576b371f01c35ee53fb15c4056fb6d74dd075a · v0.2.22**

Шесть параллельных read-only проверок, единый срез исходников и сверка приоритетных находок координатором. Код, main и рабочие PR не менялись. Аудит разделяет обнаруженные дефекты, доказанные ограничения реализации и то, что ещё нужно измерить. Приоритеты: P0 — системный блокер релиза или воспроизводимый критический результат; P1 — существенная поломка операции/совместимости или недостоверный результат; P2 — локальная UX/эксплуатационная проблема или пробел релизного контроля. **P0: 0; P1: 14; P2: 19.** Нулевой P0 не означает готовность для всех порталов.

**Вердикт:** одно нажатие из каталога уже реализовано. Универсальная подпись не доказана: каталог покрывает все территории, но четыре задокументированных E2E относятся только ко входу. Наибольший практический риск: формат PAdES и недостоверный статус доставки. История CI на проверенном SHA показывает зелёные APK/debug/release/QA/optimized unit+lint, Kotlin, Python и Go; **Android 16 instrumentation и release R8 startup smoke были пропущены**, не пройдены. Сборку и живые административные операции в ходе аудита не запускали.

## Сводная таблица подтверждённых находок

| Приоритет | ID | Направление | Дефект или граница |
| --- | --- | --- | --- |
| P1 | [CR-01](#cr-01) | Криптография | Локальный XAdES не принимает `expPolicy=FirmaAGE` |
| P1 | [CR-02](#cr-02) | Криптография | Офлайн-проверка помечает неподдерживаемый стандартный PAdES-LTA как недействительный |
| P1 | [CR-03](#cr-03) | Криптография | Явная политика PAdES не нормализует PDF SubFilter как официальный клиент |
| P1 | [CR-04](#cr-04) | Криптография | Офлайн-проверка не поддерживает policy attribute, который добавляет собственный CAdES signer |
| P1 | [CR-05](#cr-05) | Криптография | CMS внутри PAdES сериализуется в BER вместо обязательного DER |
| P1 | [CR-06](#cr-06) | Криптография | Офлайн-проверка из приложения не доходит до существующего XAdES verifier |
| P1 | [PT-01](#pt-01) | Порталы | Не весь внешний протокол `afirma://` реализован |
| P1 | [UX-05](#ux-05) | UX | При неопределённом результате POST подсказка просит сразу повторить операцию |
| P1 | [WV-01](#wv-01) | WebView | Команда очистки обещает больше, чем гарантирует API |
| P1 | [WV-02](#wv-02) | WebView | Обработчики читают текст до проверки типа сообщения |
| P1 | [WV-03](#wv-03) | WebView | Локальный опрос ошибочно считается подтверждением промежуточного сервера |
| P1 | [WV-04](#wv-04) | WebView | Загрузка квитанции из обычного WebView не наследует явно одобренный mTLS |
| P1 | [WV-05](#wv-05) | WebView | Обычный mTLS заявляет поддержку EC при выборе, но валидатор допускает только RSA |
| P1 | [WV-06](#wv-06) | WebView | Кнопка «Повторить» не снимает барьер очистки для портала без профиля |
| P2 | [PT-02](#pt-02) | Порталы | Карточка может показывать один адрес, а открывать другой |
| P2 | [PT-03](#pt-03) | Порталы | Активный каталог предлагает архивную конкурсную процедуру |
| P2 | [PT-04](#pt-04) | Порталы | Нет отдельных карточек MUFACE и национальной Mi Carpeta Ciudadana |
| P2 | [PT-05](#pt-05) | Порталы | Историческая матрица больше не отражает реализацию ACCEDA |
| P2 | [PT-06](#pt-06) | Порталы | README предлагает удалённый жест долгого нажатия |
| P2 | [REL-01](#rel-01) | Релиз | R8 smoke проверяет стартовый экран, но не операции подписи |
| P2 | [REL-02](#rel-02) | Релиз | Миграция старой настройки синхронна на холодном старте |
| P2 | [REL-03](#rel-03) | Релиз | Журнал проверки сбрасывается раньше обещанного срока |
| P2 | [REL-04](#rel-04) | Релиз | Инициализация каталога блокирует даже автономные инструменты |
| P2 | [RLY-02](#rly-02) | Go-релей | Медленный sink журналирования блокирует обслуживающие горутины |
| P2 | [RLY-03](#rly-03) | Go-релей | TLS preflight не связывает SPKI с проверенной цепочкой |
| P2 | [RLY-04](#rly-04) | Go-релей | Очистка токена не охватывает исходный буфер чтения |
| P2 | [RLY-05](#rly-05) | Go-релей | Лимит 90 секунд применяется после подготовки CONNECT, не ко всей сессии |
| P2 | [UX-01](#ux-01) | UX | Действия «Избранное» не называют портал при озвучивании |
| P2 | [UX-02](#ux-02) | UX | Гражданину показывают TLS и WebView в обычных диалогах |
| P2 | [UX-03](#ux-03) | UX | Пользователь не получает ни причины, ни следующего шага при таймауте и сбое доставки |
| P2 | [UX-04](#ux-04) | UX | Прямой выбор другого сертификата теряет доступное действие |
| P2 | [UX-06](#ux-06) | UX | Пяти языкам интерфейса не соответствуют поисковые синонимы порталов |
| P2 | [UX-07](#ux-07) | UX | Очистка журнала отменяет текущий экспорт без предупреждения |

## Разбор находок

<a id="cr-01"></a>

### P1 · CR-01 · Локальный XAdES не принимает `expPolicy=FirmaAGE`

**Код:** [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaServletInvocationParser.kt:331-348`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaServletInvocationParser.kt#L331-L348) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeXadesOptions.kt:21-38`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeXadesOptions.kt#L21-L38) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeSignaturePolicyExpansion.kt:24-33`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeSignaturePolicyExpansion.kt#L24-L33)

**Условие и механизм:** Локальный XAdES отбрасывает этот ключ правил, а развёртывание профиля AGE зарегистрировано только для CAdES/PAdES. Три-фазный серверный маршрут имеет отдельную логику; вывод его не касается.

**Исправление и проверка:** Добавить официальный идентификатор и хеш политики в подписываемые свойства XAdES, не игнорировать параметр. Проверить detached/enveloped на независимых эталонах политики AGE.

<a id="cr-02"></a>

### P1 · CR-02 · Офлайн-проверка помечает неподдерживаемый стандартный PAdES-LTA как недействительный

**Код:** [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePdfSignatureHistory.kt:53-59`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePdfSignatureHistory.kt#L53-L59) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePdfSignatureHistory.kt:111-119`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePdfSignatureHistory.kt#L111-L119) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePdfSignatureHistory.kt:150-155`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePdfSignatureHistory.kt#L150-L155) · [`app/src/main/java/dev/junta/firmamobile/verification/OfflinePadesVerifier.kt:53-58`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/verification/OfflinePadesVerifier.kt#L53-L58) · [`app/src/main/java/dev/junta/firmamobile/verification/OfflinePadesVerifier.kt:77-86`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/verification/OfflinePadesVerifier.kt#L77-L86)

**Условие и механизм:** Парсер истории допускает только определённые `/Sig` CMS-подписи, а отдельной RFC 3161 отметке времени документарного уровня не соответствует ни одна принимаемая ветка. Ошибка разбора переводится в `INVALID`, а не «этот профиль не поддерживается».

**Исправление и проверка:** Развести `UNSUPPORTED_PROFILE`, повреждённый PDF и неверную подпись; добавить проверку цепочки ревизий и timestamp. Проверить на независимом B-LTA и отдельно на повреждённой копии.

<a id="cr-03"></a>

### P1 · CR-03 · Явная политика PAdES не нормализует PDF SubFilter как официальный клиент

**Код:** [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePadesOptions.kt:26-46`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePadesOptions.kt#L26-L46) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePadesEngine.kt:63-77`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePadesEngine.kt#L63-L77)

**Условие и механизм:** При штатной комбинации явного идентификатора политики и `adbe.pkcs7.detached` приложение сохраняет выбранный SubFilter. Зафиксированная реализация Cliente @firma при `policyIdentifier` принудительно выставляет `ETSI.CAdES.detached`. Это расхождение результата, а не утверждение, что вся подпись криптографически недействительна.

**Исправление и проверка:** Нормализовать эффективный SubFilter после проверки политики. Сверить записанное поле PDF и policy attribute CMS с независимым эталоном.

<a id="cr-04"></a>

### P1 · CR-04 · Офлайн-проверка не поддерживает policy attribute, который добавляет собственный CAdES signer

**Код:** [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCadesEngine.kt:97-105`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCadesEngine.kt#L97-L105) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCadesPolicy.kt:38-44`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCadesPolicy.kt#L38-L44) · [`app/src/main/java/dev/junta/firmamobile/verification/OfflineCmsAttributePolicy.kt:56-77`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/verification/OfflineCmsAttributePolicy.kt#L56-L77) · [`app/src/main/java/dev/junta/firmamobile/verification/OfflineCmsVerifier.kt:63-68`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/verification/OfflineCmsVerifier.kt#L63-L68)

**Условие и механизм:** Генератор включает подписанный атрибут политики; verifier отвергает его по списку допустимых атрибутов даже при корректной подписи. Отдельно симметрии нет и в лимитах: native input 8 MiB, офлайн оригинал до 512 KiB.

**Исправление и проверка:** Валидировать ASN.1 policy attribute, не выдавая неизвестную политику за доверенную. Добавить round-trip для SHA-256/384/512 и согласовать ограничения по размеру.

<a id="cr-05"></a>

### P1 · CR-05 · CMS внутри PAdES сериализуется в BER вместо обязательного DER

**Код:** [`gradle/libs.versions.toml:16`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/gradle/libs.versions.toml#L16) · [`gradle/libs.versions.toml:44-45`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/gradle/libs.versions.toml#L44-L45) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCadesEngine.kt:132-149`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCadesEngine.kt#L132-L149) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePadesEngine.kt:73-84`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativePadesEngine.kt#L73-L84) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCmsBounds.kt:21-28`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/NativeCmsBounds.kt#L21-L28)

**Условие и механизм:** Генератор BC 1.86 оставлен с BER-по-умолчанию; с набором сертификатов строит BER SignedData. PDF получает исходные байты, а локальная проверка допускает оба кодирования, не подтверждая PAdES DER. Общий CMS по RFC 5652 отличается: само наличие BER не делает обычный CMS неверным.

**Исправление и проверка:** Явно сериализовать DER для выхода PAdES, проверить извлечённый CMS без PDF-padding независимым DER-парсером с побайтовой пересериализацией и внешним валидатором. Не ослаблять проверку входа.

<a id="cr-06"></a>

### P1 · CR-06 · Офлайн-проверка из приложения не доходит до существующего XAdES verifier

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationPicker.kt:43-47`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationPicker.kt#L43-L47) · [`app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationController.kt:22`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationController.kt#L22) · [`app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationController.kt:76`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationController.kt#L76) · [`app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationWorker.kt:30-44`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/offlineverification/OfflineVerificationWorker.kt#L30-L44) · [`app/src/main/java/dev/junta/firmamobile/signing/XsigVerifier.kt:15-41`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/signing/XsigVerifier.kt#L15-L41)

**Условие и механизм:** Picker не ограничивает тип, worker маршрутизирует только PDF и остальное как CMS. Существующий verifier `.xsig` не подключён к этому входу; обычный XML там не верифицируется.

**Исправление и проверка:** Различать ограниченный XML по содержимому до CMS fallback и вызывать подходящий verifier. Проверить выбор SAF на независимых XAdES-образцах, не приписывать поддержку всех XAdES-профилей.

<a id="pt-01"></a>

### P1 · PT-01 · Не весь внешний протокол `afirma://` реализован

**Код:** [`app/src/main/AndroidManifest.xml:52-59`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/AndroidManifest.xml#L52-L59) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaServletInvocationParser.kt:29-48`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaServletInvocationParser.kt#L29-L48) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaServletInvocationParser.kt:211-228`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaServletInvocationParser.kt#L211-L228) · [`docs/compatibility/2026-11-10-external-autofirma-protocol-boundary.md:34-56`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/docs/compatibility/2026-11-10-external-autofirma-protocol-boundary.md#L34-L56)

**Условие и механизм:** Фильтр принимает схему целиком, парсер не поддерживает `save`, desktop WebSocket и внешнюю форму retrieval `fileid + rtservlet`; некоторые внутренние маршруты поддерживаются. Это доказанная граница реализации, не провал каждого портала и не основание открывать localhost.

**Исправление и проверка:** Раздельно заявлять режимы; для безопасных мобильных сценариев тестировать scoped SAF save и точную внешнюю форму retrieval; при неподдержке дать понятный ручной выход.

<a id="ux-05"></a>

### P1 · UX-05 · При неопределённом результате POST подсказка просит сразу повторить операцию

**Код:** [`app/src/main/java/dev/junta/firmamobile/signing/TriPhaseExecutionAdapter.kt:132-145`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/signing/TriPhaseExecutionAdapter.kt#L132-L145) · [`app/src/main/java/dev/junta/firmamobile/signing/TriPhaseExecutionAdapter.kt:219-239`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/signing/TriPhaseExecutionAdapter.kt#L219-L239) · [`app/src/main/java/dev/junta/firmamobile/network/DirectFirstProfileHttpTransport.kt:113-139`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/network/DirectFirstProfileHttpTransport.kt#L113-L139) · [`app/src/main/java/dev/junta/firmamobile/ui/SigningStatusDialog.kt:48-54`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/SigningStatusDialog.kt#L48-L54) · [`app/src/main/res/values/strings.xml:114`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/strings.xml#L114) · [`app/src/main/res/values/strings.xml:225`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/strings.xml#L225)

**Условие и механизм:** После начатой записи сеть может оборваться, хотя ведомство уже получило запрос. Все пять локалей трифазного экрана предлагают начать заново; это создаёт риск дублирования, но дублирование на живом портале не наблюдалось.

**Исправление и проверка:** В пяти языках заменить на «не знаем, получила ли sede; проверьте статус или квитанцию прежде, чем подписывать повторно». Общая модель для «не отправлено» и «неизвестно», без автоматического повтора.

<a id="wv-01"></a>

### P1 · WV-01 · Команда очистки обещает больше, чем гарантирует API

**Код:** [`app/src/main/java/dev/junta/firmamobile/browser/SiteDataCleaner.kt:20-47`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/SiteDataCleaner.kt#L20-L47) · [`app/src/main/java/dev/junta/firmamobile/browser/SiteDataCleaner.kt:107-126`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/SiteDataCleaner.kt#L107-L126) · [`app/src/main/java/dev/junta/firmamobile/browser/TrustedJuntaWebView.kt:81-86`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/TrustedJuntaWebView.kt#L81-L86) · [`app/src/main/res/values/strings.xml:64-78`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/strings.xml#L64-L78)

**Условие и механизм:** Очистка конкретного сайта полагается на `WebStorage.deleteOrigin()` (по контракту Web SQL), веб-хранилище DOM включено. Глобальный результат не ждёт подтверждения старого API удаления данных. Это дефект контракта и текста, не доказанный межсайтовый доступ.

**Исправление и проверка:** По возможности применять API AndroidX с подтверждением завершения, заранее объяснить реальную область удаления, иначе показывать частичный результат. Проверить localStorage, IndexedDB, cookies и области разных сайтов.

<a id="wv-02"></a>

### P1 · WV-02 · Обработчики читают текст до проверки типа сообщения

**Код:** [`app/src/main/java/dev/junta/firmamobile/browser/UniversalAfirmaRelayBridge.kt:328-340`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/UniversalAfirmaRelayBridge.kt#L328-L340) · [`app/src/main/java/dev/junta/firmamobile/browser/WebMessageBridge.kt:296-307`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/WebMessageBridge.kt#L296-L307) · [`app/src/main/java/dev/junta/firmamobile/browser/VerifiedAfirmaFrameBridge.kt:59-68`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/VerifiedAfirmaFrameBridge.kt#L59-L68)

**Условие и механизм:** Строковый getter AndroidX в неподдерживаемом типе выбрасывает исключение до предусмотренной ветки отказа. Последствия на конкретной версии WebView динамически не проверялись.

**Исправление и проверка:** Вынести общую проверку типа перед getter, как в существующем frame bridge, и покрыть контракт тестом адаптера.

<a id="wv-03"></a>

### P1 · WV-03 · Локальный опрос ошибочно считается подтверждением промежуточного сервера

**Код:** [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaRelayStore.kt:139-149`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaRelayStore.kt#L139-L149) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaRelayStore.kt:172-177`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaRelayStore.kt#L172-L177) · [`app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaRelayTransports.kt:11-31`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/afirma/servlet/AfirmaRelayTransports.kt#L11-L31) · [`app/src/main/java/dev/junta/firmamobile/browser/UniversalAfirmaRelayBridge.kt:340-352`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/UniversalAfirmaRelayBridge.kt#L340-L352) · [`app/src/main/java/dev/junta/firmamobile/ui/NativeAfirmaConsentDialog.kt:199-205`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/NativeAfirmaConsentDialog.kt#L199-L205) · [`app/src/main/res/values/strings.xml:224`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/strings.xml#L224)

**Условие и механизм:** Нативное чтение удаляет результат и завершает receipt раньше передачи в JavaScript. Страница может смениться или доставка потеряться; даже удачный локальный ответ не равен ответу сервера. UI тем не менее говорит, что сервер подтвердил сохранение.

**Исправление и проверка:** Развести «получено страницей», «подтверждено сервером» и «доставка не подтверждена». Принимать ограниченное подтверждение из того же документа, не повторять автоматически неопределённую операцию.

<a id="wv-04"></a>

### P1 · WV-04 · Загрузка квитанции из обычного WebView не наследует явно одобренный mTLS

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt:1487-1519`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt#L1487-L1519) · [`app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt:1840-1854`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt#L1840-L1854) · [`app/src/main/java/dev/junta/firmamobile/browser/download/BrowserDownloadCapture.kt:34`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/download/BrowserDownloadCapture.kt#L34) · [`app/src/main/java/dev/junta/firmamobile/browser/download/BrowserDownloadCapture.kt:73-85`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/download/BrowserDownloadCapture.kt#L73-L85) · [`app/src/main/java/dev/junta/firmamobile/browser/download/DocumentDownloadTransport.kt:128-137`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/download/DocumentDownloadTransport.kt#L128-L137)

**Условие и механизм:** Обычный/in-place путь не передаёт download identity provider, а независимый клиент загрузки без него остаётся без клиентского сертификата. Это касается GET, который сам требует mTLS. Квитанции только с cookie не затронуты; конкретный живой портал не проверен.

**Исправление и проверка:** Явно выдавать право на скачивание для того же host/port, привязать его к идентичности и блокировке, не переносить разрешение при редиректе. Отдельный стенд для квитанций на том же origin.

<a id="wv-05"></a>

### P1 · WV-05 · Обычный mTLS заявляет поддержку EC при выборе, но валидатор допускает только RSA

**Код:** [`app/src/main/java/dev/junta/firmamobile/browser/ClientCertificateValidation.kt:11-30`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/ClientCertificateValidation.kt#L11-L30) · [`app/src/main/java/dev/junta/firmamobile/browser/InteractiveClientAuthController.kt:248-255`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/InteractiveClientAuthController.kt#L248-L255)

**Условие и механизм:** Входной набор по умолчанию содержит RSA/EC, но дальше алгоритм кроме RSA отклоняется. Это ограничение идентификации в WebView, не общий вывод о поддержке ECDSA в подписи документов.

**Исправление и проверка:** Пока документировать RSA-ограничение и не предлагать неподдерживаемый тип; расширять только после проверки провайдера, реального ключа, TLS handshake и границ согласия.

<a id="wv-06"></a>

### P1 · WV-06 · Кнопка «Повторить» не снимает барьер очистки для портала без профиля

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/BrowserPageStatus.kt:30-35`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserPageStatus.kt#L30-L35) · [`app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt:879-896`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt#L879-L896) · [`app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt:1406`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt#L1406) · [`app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt:1425-1431`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserScreen.kt#L1425-L1431) · [`app/src/main/java/dev/junta/firmamobile/browser/ClientCertPreferenceCoordinator.kt:43-72`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/ClientCertPreferenceCoordinator.kt#L43-L72) · [`app/src/main/java/dev/junta/firmamobile/browser/ClientCertPreferenceCoordinator.kt:106-115`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/ClientCertPreferenceCoordinator.kt#L106-L115)

**Условие и механизм:** После ошибки очистки кэша клиентских сертификатов WebView заблокирован. Для портала без профиля обработчик retry сразу выходит, не повторяя процессную очистку; экран может остаться заблокированным. Невозможность восстановления через полный перезапуск не утверждается.

**Исправление и проверка:** Независимо повторять общую очистку, не снимать барьер до подтверждения успеха. Проверить восстановление после ошибки с профилем и без него.

<a id="pt-02"></a>

### P2 · PT-02 · Карточка может показывать один адрес, а открывать другой

**Код:** [`app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt:145-163`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt#L145-L163) · [`app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt:63-86`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt#L63-L86) · [`app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt:109-116`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt#L109-L116) · [`app/src/main/res/raw/public_portal_catalog_v1.json:192-206`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L192-L206)

**Условие и механизм:** Подпись использует entryUrl.host, переход — launchUrl. У 48/183 хосты отличаются, в том числе маршрут SEPE к REG-AGE; в некоторых делегированных профилях ещё и меняется название. Делегирование само по себе штатно, неверна подсказка пользователю.

**Исправление и проверка:** Показывать название процедуры и органа отдельно от фактического адреса назначения; отразить факт делегации. Тест каталога на отличающиеся хосты и одинаковые target profiles.

<a id="pt-03"></a>

### P2 · PT-03 · Активный каталог предлагает архивную конкурсную процедуру

**Код:** [`app/src/main/res/raw/public_portal_catalog_v1.json:1871-1889`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L1871-L1889)

**Условие и механизм:** Строка Liceo Cervantes Roma описывает приём заявлений 30.03–13.04.2026 и всё ещё является карточкой каталога. Это устаревший сценарий, не доказанный 404.

**Исправление и проверка:** Сохранить старый маршрут в архиве доказательств, заменить карточку устойчивой страницей или фильтровать по периоду подачи.

<a id="pt-04"></a>

### P2 · PT-04 · Нет отдельных карточек MUFACE и национальной Mi Carpeta Ciudadana

**Код:** [`app/src/main/res/raw/public_portal_catalog_v1.json:5-5374`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L5-L5374) · [`app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt:29-39`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt#L29-L39)

**Условие и механизм:** Каталог обрабатывает только упакованные записи: этих двух федеральных сервисов среди 183 нет. Похожие муниципальные карточки не являются федеральным сервисом. Cl@ve как вспомогательный провайдер не обязана быть отдельным результатом.

**Исправление и проверка:** Добавить официальные browse-only входы; возможность входа через Cl@ve не приравнивать к поддержке подписи.

<a id="pt-05"></a>

### P2 · PT-05 · Историческая матрица больше не отражает реализацию ACCEDA

**Код:** [`docs/compatibility/spanish-government-signing-matrix.md:40-46`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/docs/compatibility/spanish-government-signing-matrix.md#L40-L46) · [`docs/compatibility/spanish-government-signing-matrix.md:72-76`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/docs/compatibility/spanish-government-signing-matrix.md#L72-L76) · [`app/src/main/res/raw/public_portal_catalog_v1.json:70-100`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L70-L100) · [`app/src/main/java/dev/junta/firmamobile/signing/ProtocolAdapterRegistry.kt:293-299`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/signing/ProtocolAdapterRegistry.kt#L293-L299)

**Условие и механизм:** Матрица датирована июлем и говорит «не реализовано». В текущем main скоуп локальной PAdES реализации уже присутствует, но принятие живым порталом не подтверждено.

**Исправление и проверка:** Пометить старую матрицу архивным срезом, ссылаться на свежую матрицу, разделить реализованный адаптер и подтверждение конкретной операции.

<a id="pt-06"></a>

### P2 · PT-06 · README предлагает удалённый жест долгого нажатия

**Код:** [`README.md:32-36`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/README.md#L32-L36) · [`app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt:105-117`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt#L105-L117) · [`app/src/test/java/dev/junta/firmamobile/catalog/CatalogSimplicityTest.kt:78-87`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/test/java/dev/junta/firmamobile/catalog/CatalogSimplicityTest.kt#L78-L87)

**Условие и механизм:** Инструкция ведёт в `Abrir en modo universal` через длинный жест; текущий код только с onClick, тест сознательно проверяет отсутствие длинного нажатия.

**Исправление и проверка:** Исправить README на текущее одно нажатие, старую инструкцию архивировать. Не возвращать меню режимов.

<a id="rel-01"></a>

### P2 · REL-01 · R8 smoke проверяет стартовый экран, но не операции подписи

**Код:** [`app/build.gradle.kts:205-216`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/build.gradle.kts#L205-L216) · [`app/build.gradle.kts:265-293`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/build.gradle.kts#L265-L293) · [`.github/workflows/ci.yml:607-619`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/.github/workflows/ci.yml#L607-L619) · [`scripts/ci/release-r8-smoke.sh:56-72`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/scripts/ci/release-r8-smoke.sh#L56-L72) · [`scripts/ci/release-r8-smoke.sh:125-133`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/scripts/ci/release-r8-smoke.sh#L125-L133)

**Условие и механизм:** Автоматический функциональный device suite работает на неминифицированном QA-варианте. Положительный smoke подтверждает экран, а не сохранение поведения криптографии после R8. Поломка R8 не подтверждена.

**Исправление и проверка:** Сохранить короткий smoke и добавить тест оптимизированного APK: синтетические сертификаты и независимая валидация PDF/CMS/XML.

<a id="rel-02"></a>

### P2 · REL-02 · Миграция старой настройки синхронна на холодном старте

**Код:** [`app/src/main/java/dev/junta/firmamobile/JuntaFirmaApplication.kt:68-73`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/JuntaFirmaApplication.kt#L68-L73) · [`app/src/main/java/dev/junta/firmamobile/profile/ProfileScopePreferences.kt:6-18`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/profile/ProfileScopePreferences.kt#L6-L18)

**Условие и механизм:** Каждый старт читает SharedPreferences; на обновлённых устройствах с прежним флагом true выполняется синхронный commit. Влияние на TTID без замеров неизвестно.

**Исправление и проверка:** Сохранить безопасное значение и перенести идемпотентную миграцию с главного потока. Измерить первый старт отдельно от прогретого.

<a id="rel-03"></a>

### P2 · REL-03 · Журнал проверки сбрасывается раньше обещанного срока

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt:104`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt#L104) · [`app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt:140-143`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt#L140-L143) · [`app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalHome.kt:16-25`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalHome.kt#L16-L25) · [`app/src/main/java/dev/junta/firmamobile/MainActivity.kt:365-413`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/MainActivity.kt#L365-L413) · [`app/src/main/java/dev/junta/firmamobile/MainActivity.kt:449`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/MainActivity.kt#L449) · [`app/src/main/res/values/verification_journal_strings.xml:5-9`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/verification_journal_strings.xml#L5-L9)

**Условие и механизм:** Журнал живёт в `remember` экрана сертификата. Переход в каталог удаляет этот экран из back stack; при возврате в той же Activity журнал уже пуст, хотя UI говорит о текущей сессии.

**Исправление и проверка:** Вынести ограниченный журнал в session-scoped owner Activity, не сохранять на диск. Проверить возврат из каталога и очистку после завершения сессии.

<a id="rel-04"></a>

### P2 · REL-04 · Инициализация каталога блокирует даже автономные инструменты

**Код:** [`app/src/main/java/dev/junta/firmamobile/MainActivity.kt:183-223`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/MainActivity.kt#L183-L223) · [`app/src/main/java/dev/junta/firmamobile/MainActivity.kt:393-413`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/MainActivity.kt#L393-L413) · [`app/src/main/java/dev/junta/firmamobile/JuntaFirmaApplication.kt:19-30`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/JuntaFirmaApplication.kt#L19-L30) · [`app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt:138-145`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt#L138-L145)

**Условие и механизм:** Loader/Retry до успешного разбора и индекса каталога заменяет домашний экран, где лежат локальные подпись и проверка. Наличие текущей поломки каталога или конкретной задержки не утверждается.

**Исправление и проверка:** Рисовать независимый home первым, каталог и индекс инициализировать асинхронно и независимо, дать локальным действиям работать при ошибке каталога. Тест подмены loader и базовый замер TTID.

<a id="rly-02"></a>

### P2 · RLY-02 · Медленный sink журналирования блокирует обслуживающие горутины

**Код:** [`ws024-relay/internal/relay/audit.go:119-154`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/audit.go#L119-L154) · [`ws024-relay/internal/relay/server.go:237-242`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L237-L242) · [`ws024-relay/internal/relay/server.go:260-289`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L260-L289) · [`ws024-relay/cmd/ws024-relay/main.go:341-349`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/cmd/ws024-relay/main.go#L341-L349)

**Условие и механизм:** Общий mutex удерживается во время синхронного Write без дедлайна; остановка ждёт обработчики. Последствие условное: зависший sink, а не наблюдавшийся deadlock.

**Исправление и проверка:** Добавить ограниченный по времени sink/очередь с подтверждением и с явным отказом при перегрузке; не терять аудит молча.

<a id="rly-03"></a>

### P2 · RLY-03 · TLS preflight не связывает SPKI с проверенной цепочкой

**Код:** [`ws024-relay/deploy/verify-outer-tls.sh:135-141`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/deploy/verify-outer-tls.sh#L135-L141) · [`ws024-relay/deploy/verify-outer-tls.sh:185-204`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/deploy/verify-outer-tls.sh#L185-L204) · [`ws024-relay/DEPLOYMENT.md:83-95`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/DEPLOYMENT.md#L83-L95)

**Условие и механизм:** TLS-проверка и сравнение SPKI выполняются отдельно, SPKI проверяется по представленным сертификатам, а не по тому сертификату/пути, который проверен TLS. Вывод касается QA-скрипта, не Android-клиента.

**Исправление и проверка:** Привязать проверку к выбранному проверенному leaf или явно разрешённой проверенной цепочке. Только тестовые сертификаты; не менять trust policy приложения.

<a id="rly-04"></a>

### P2 · RLY-04 · Очистка токена не охватывает исходный буфер чтения

**Код:** [`ws024-relay/internal/relay/server.go:217-231`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L217-L231) · [`ws024-relay/internal/relay/server.go:260-264`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L260-L264) · [`ws024-relay/internal/relay/connect.go:32-50`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/connect.go#L32-L50) · [`ws024-relay/internal/relay/connect.go:127-130`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/connect.go#L127-L130)

**Условие и механизм:** Уничтожаются копия токена и рабочий буфер парсера, но bufio хранит уже прочитанные байты до их перезаписи или GC. Сетевая утечка не установлена.

**Исправление и проверка:** Стирать разобранный префикс в собственном ограниченном буфере, сохраняя непрочитанные данные туннеля. Не заявлять полное стирание внутренних буферов TLS.

<a id="rly-05"></a>

### P2 · RLY-05 · Лимит 90 секунд применяется после подготовки CONNECT, не ко всей сессии

**Код:** [`docs/superpowers/specs/2026-07-28-ws024-secure-tunnel-design.md:301-311`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/docs/superpowers/specs/2026-07-28-ws024-secure-tunnel-design.md#L301-L311) · [`ws024-relay/internal/relay/pump.go:158-161`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/pump.go#L158-L161) · [`ws024-relay/internal/relay/server.go:197-218`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L197-L218) · [`ws024-relay/internal/relay/server.go:237-260`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L237-L260) · [`ws024-relay/internal/relay/server.go:306-315`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/internal/relay/server.go#L306-L315)

**Условие и механизм:** Таймер запускается после TLS, заголовка и соединения с upstream; допустимая сессия может превысить обещанное общее время.

**Исправление и проверка:** Один абсолютный дедлайн от приёма соединения с общим бюджетом для фаз или точная документация, если 90 секунд предназначены только для передачи.

<a id="ux-01"></a>

### P2 · UX-01 · Действия «Избранное» не называют портал при озвучивании

**Код:** [`app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt:82-91`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt#L82-L91) · [`app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt:180-210`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/CatalogPortalCard.kt#L180-L210)

**Условие и механизм:** Независимые от карточки кнопки используют одинаковое описание, без `displayName`. На нескольких строках действие не различимо по названию.

**Исправление и проверка:** Добавить локализованное описание с названием портала и явной семантикой состояния.

<a id="ux-02"></a>

### P2 · UX-02 · Гражданину показывают TLS и WebView в обычных диалогах

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/InteractiveClientAuthDialog.kt:37-45`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/InteractiveClientAuthDialog.kt#L37-L45) · [`app/src/main/java/dev/junta/firmamobile/ui/BrowserConfirmationDialogs.kt:175-185`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/BrowserConfirmationDialogs.kt#L175-L185) · [`app/src/main/res/values/strings.xml:196-200`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/strings.xml#L196-L200) · [`app/src/main/java/dev/junta/firmamobile/browser/HttpAuthWebViewClient.kt:120-128`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/browser/HttpAuthWebViewClient.kt#L120-L128) · [`app/src/main/res/values/http_auth_strings.xml:7`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/http_auth_strings.xml#L7)

**Условие и механизм:** Технические названия появляются в потоке идентификации и подтверждения; термины не объясняют, подписывается ли документ.

**Исправление и проверка:** Прямо разделить «Войти с сертификатом» / «Подписать документ»; техническую часть оставить в деталях; сохранить получателя и предупреждение «документ не подписывается».

<a id="ux-03"></a>

### P2 · UX-03 · Пользователь не получает ни причины, ни следующего шага при таймауте и сбое доставки

**Код:** [`app/src/main/java/dev/junta/firmamobile/signing/SigningCoordinator.kt:314-323`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/signing/SigningCoordinator.kt#L314-L323) · [`app/src/main/java/dev/junta/firmamobile/signing/SigningCoordinator.kt:521-534`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/signing/SigningCoordinator.kt#L521-L534) · [`app/src/main/java/dev/junta/firmamobile/ui/SigningStatusDialog.kt:43-60`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/SigningStatusDialog.kt#L43-L60) · [`app/src/main/res/values/strings.xml:118`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/values/strings.xml#L118)

**Условие и механизм:** Реальные исходы `RESULT_DELIVERY_FAILED` и `REQUEST_EXPIRED` проходят в общий fallback вместо понятных инструкций. Перевод префикса кода не объясняет статус.

**Исправление и проверка:** Для каждого статуса дать локализованную причину и действие. Если доставка неопределённа, сначала проверить статус trámite, а не повторять вслепую. Оставить код под «Подробности».

<a id="ux-04"></a>

### P2 · UX-04 · Прямой выбор другого сертификата теряет доступное действие

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt:375-396`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt#L375-L396) · [`app/src/main/java/dev/junta/firmamobile/ui/FirmaHardware.kt:268-277`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/FirmaHardware.kt#L268-L277) · [`app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt:461-464`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/AppRoot.kt#L461-L464)

**Условие и механизм:** Пользовательская `clearAndSetSemantics` стоит перед добавленным `.clickable` и очищает последующую action-семантику. Альтернативный вариант остаётся в меню.

**Исправление и проверка:** Использовать дополняющую semantics или явно сохранить onClick. Compose-проверка наличия действия плюс реальная активация в TalkBack.

<a id="ux-06"></a>

### P2 · UX-06 · Пяти языкам интерфейса не соответствуют поисковые синонимы порталов

**Код:** [`app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt:29-39`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/PortalCatalogRepository.kt#L29-L39) · [`app/src/main/java/dev/junta/firmamobile/catalog/CatalogSearchIndex.kt:31-55`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/catalog/CatalogSearchIndex.kt#L31-L55) · [`app/src/main/java/dev/junta/firmamobile/profile/SiteProfileCatalogParser.kt:4335-4336`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/profile/SiteProfileCatalogParser.kt#L4335-L4336) · [`app/src/main/res/raw/public_portal_catalog_v1.json:5257-5265`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L5257-L5265)

**Условие и механизм:** Поиск индексирует исходные имена, территорию и назначение, а нормализация убирает диакритику, но не переводит. Например, `youth card` не находит андалусский Carné Joven по английскому смыслу.

**Исправление и проверка:** Добавить локализованные псевдонимы по portalId, не заменяя официальные названия. Проверить испанский, английский и региональные варианты.

<a id="ux-07"></a>

### P2 · UX-07 · Очистка журнала отменяет текущий экспорт без предупреждения

**Код:** [`app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalContent.kt:69-79`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalContent.kt#L69-L79) · [`app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalDialog.kt:43-46`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalDialog.kt#L43-L46) · [`app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalController.kt:63-68`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalController.kt#L63-L68) · [`app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalController.kt:77-84`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/ui/history/VerificationJournalController.kt#L77-L84) · [`app/src/main/java/dev/junta/firmamobile/history/InMemoryOperationJournal.kt:42-47`](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/java/dev/junta/firmamobile/history/InMemoryOperationJournal.kt#L42-L47)

**Условие и механизм:** Действие очистки остаётся доступным во время экспорта. Контроллер отменяет текущую работу и сразу удаляет записи. Это установленное поведение; частично записанный файл на устройстве не проверялся.

**Исправление и проверка:** Развести отмену экспорта и очистку, отключить очистку при записи или явно описать её последствия. Однократно подтверждать стирание непустого журнала.

## Рекомендации и границы по направлениям

### 1. Порталы, территориальный охват и AutoFirma

Каталог: **183 строки, все 19 территориальных кодов (17 CCAA + Сеута + Мелилья) и отдельный ES/AGE, 179 E2E_PENDING, 4 E2E_VERIFIED**. Четыре подтверждения исторические и ограничены идентификацией: Carné Joven de Andalucía (mTLS), Oficina Virtual Andalucía, Aragón SIRAW и Universidad de Zaragoza (CAdES login). Никакое из четырёх не является доказательством приёма подписанного заявления или получения квитанции. Две записи для автономных городов не означают, что обе умеют подавать документ: Ceuta — QA-навигация, Melilla — известный QA batch CAdES, без E2E.

| Приоритетная точка | Что установлено | Что ещё надо проверить |
|---|---|---|
| AGE REG-AGE / ACCEDA | REG-AGE — обработка ограниченным адаптером. ACCEDA — код PAdES и наблюдавшийся профиль, не живое принятие. Старый адрес PAG перенаправляет на новый; это не подтверждённый 404. | Официальный стенд: валидный документ, контроль результата, скачивание квитанции; исключить двойную подачу. |
| AEAT | Публичный вход и описание личного кабинета; проверка TLS/login не равна подписи. | Раздельно воспроизвести на стенде login, подпись и квитанцию на реальном Android; фиксировать операцию и тип сертификата. |
| Seguridad Social / Import@ss | Публичная Sede прямо ограничивает мобильную AutoFirma для описанного потока; это не означает недоступность всех услуг, SMS или Cl@ve. | Снять отдельные контрактные профили для браузерной идентификации и для каждой ограниченной операции с подписью. |
| SEPE / DGT | Официальный внешний переход REG у SEPE; у DGT опубликована страница проверки оборудования, которая не доказывает принятие документа. | Показать фактическое назначение, фиксировать каждую операцию вместо одного статуса «совместимо». |
| Cl@ve / Mi Carpeta Ciudadana / MUFACE | Cl@ve — отдельная федерация идентичности, не транспорт подписи. Два федеральных сервиса отсутствуют в каталоге как отдельные карточки. | Добавить публичные входы; различать клиентскую подпись и квитанцию, уже подписанную самим ведомством. |
| CCAA / Ceuta / Melilla | Присутствие URL, iframe-контракта или механизма делегирования не доказывает прохождение шагов. | По каждой территории: официальный публичный вход → login → подпись → приём → квитанция, плюс тип AutoScript, WebView и версия APK. |

**Статический региональный срез каталога** (ссылки на строки отчётного коммита, не сертификат совместимости):

- Andalucía и Aragón — исторические входы: [Andalucía:5257–5316](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L5257-L5316), [Aragón:392–420](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/src/main/res/raw/public_portal_catalog_v1.json#L392-L420).
- Madrid 337–390, Castilla y León 2894–2920, Ceuta 3019–3045, Murcia 3252–3280: примеры границ навигации. Asturias 2680–2737, Cataluña 2957–3016, Comunitat Valenciana 3085–3113, Navarra 3281–3313, Euskadi 3314–3344, La Rioja от 3346: ограниченные примеры TLS/входа QA, не квитанция.
- Baleares 2738–2768 (PAdES batch), Extremadura 3116–3151 и Melilla 3048–3082 (batch), Canarias 2796–2826 и Cantabria 2860–2892 (CAdES), Castilla-La Mancha 2921–2955 (XAdES+TLS), Galicia 3215–3250 (документ, вложения отдельно): отдельные контракты, без живой подачи E2E.

Хранить матрицу **портал × процедура × операция × транспорт × версия Android/WebView × тип сертификата × дата доказательства**. Развести local/triphase/batch, storage/retrieve, iframe и mTLS. Не показывать «поддерживается» по наличию ссылки; статус «в разработке» или безопасный ручной выход лучше ошибочного результата.

### 2. Совместимость криптографии

Сверять отдельно wire format, криптографическую целостность, доверие к цепочке/отзыв, policy AGE и решение портала. Офлайн-проверка не равна VALIDe. Первые гейты: извлечённый из PDF CMS в DER; одинаковая effective policy в CAdES, PAdES и XAdES; классификация timestamp/неподдерживаемого профиля против фактического нарушения подписи. Использовать независимо изготовленные CAdES/XAdES/PAdES, положительные/отрицательные эталоны на SHA-256/384/512, собственный round-trip в обе стороны, отдельную проверку LTA/нескольких ревизий. Устройство с настоящим StrongBox/TEE и сценарий Android KeyChain не считать подтверждёнными. Текущий импорт аппаратного хранилища и доступность EC в отдельном криптопровайдере не гарантируют EC mTLS и не означают поддержку произвольных ключей KeyChain. Сверка кода общего обмена не выявила общего отказа AES: CBC/IV, URL-safe Base64 и обработка последнего сегмента legacy DES согласуются с опубликованными схемами AutoScript; это не подтверждает работу каждого сервлета.

### 3. WebView, сертификаты и границы сессии

Сначала устранить ложное подтверждение и сделать восстановление очистки. Привязка frame/документа, перепроверка владельца при TLS-согласии, запрет неатрибутированных iframe-вызовов и освобождение WebView уже есть; не превращать аудит в заявление о найденной утечке ключей. Для регрессии отдельно проверять завершение навигации и уничтожение WebView, смену/блокировку сертификата, одноразовое подтверждение доставки и отказ UI при неопределённости. На стенде проверить штатную mTLS-квитанцию; dedicated-ветка уже привязывает ключ к тому же host:443, её не расширять на другие адреса. Проверка same-origin модального iframe для одного портала не покрывает все iframe.

### 4. UX, доступность и локализация

Статическая сверка пяти основных наборов es, ca, eu, gl, en: по **614 ключей** (строки/массивы/множественные формы), без отсутствующих ключей и обнаруженных несовпадений пронумерованных плейсхолдеров. Это не лингвистическая или визуальная сертификация. В публичной дорожке оставить одно действие из карточки; явное подтверждение подписи и отдельное согласие на раскрытие сертификата сохранить. Адрес получателя, факт входа/подписи, результат, безопасное действие — на основном слое; «TLS», «WebView», коды и режимы — только в деталях. Не объявлять весь UX сломанным: основной one-tap уже реализован. Проверить 320/360 dp, 200%, TalkBack, системный шрифт, клавиатуру и ночную тему (отдельно три узкие плитки сохранения разблокировки — гипотеза обрезания, не наблюдение) по всем критическим потокам, на всех языках; отдельно редактура ca/eu/gl носителями.

### 5. Go-релей и мобильная сеть

[Deployment scope](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/ws024-relay/DEPLOYMENT.md#L1-L8): QA-only, production WS024 работает direct-only. В обычных путях pump закрывает и дожидается обоих workers, общего доказанного goroutine leak не найдено. Релей намеренно не повторяет уже возможную принятую операцию; DNS-выбор только первого проверенного адреса — установленное проектное ограничение, не включено в таблицу багов. Не добавлять повтор подписания при разрыве Wi‑Fi ↔ мобильная сеть. Тестировать отмену и понятную неопределённость доставки, абсолютный deadline и отказ журнала на изолированном стенде. [Зафиксированный Go CI](https://github.com/zaguzovmaksim0-hue/workspace-47/actions/runs/47909125253/job/146941500012): unit/race/vet/build и проверка достижимых уязвимостей зависимостей прошли; новых локальных Go-прогонов не заявлено.

### 6. Архитектура и готовность к релизу

Android/Kotlin, Compose + WebView, Gradle, minSdk 26, targetSdk 36, compileSdk 37, версия 0.2.22 / 24; Go-релей отдельно. BrowserScreen — 2 222 строки, AppRoot — 777. Сам по себе объём файла не доказывает ANR или большую задержку. Выделить независимые владельцы WebView/session, загрузки и consent; держать в AppRoot только компоновку, состояние журнала — на время сессии. Права к местоположению и уведомлениям имеют реальные пути для функций региона/напоминаний: не объявлять их лишними только из-за манифеста. Проверить merged release manifest и достижимость используемой сети/зависимостей; [Текущие R8 keep-правила:1–8](https://github.com/zaguzovmaksim0-hue/workspace-47/blob/c9576b371f01c35ee53fb15c4056fb6d74dd075a/app/proguard-rules.pro#L1-L8) широко сохраняют BC/XMLSec/PDFBox. Сужать их только после теста оптимизированного APK и сравнения размера DEX. Практические измерения: Macrobenchmark cold/warm и startup trace на среднем устройстве, trace открытия каталога, ротация/разблокировка, прокрутка, падение процесса. Использовать медиану и p95, не обещать ускорение без базовых замеров.

## Топ-5 первых улучшений

1. **Исправить выход PAdES на DER и совместимость AGE**, включая policy-SubFilter. Это затрагивает формат того результата, который получает ведомство. Внешний валидатор — обязательный гейт.
2. **Развести статусы доставки и завершение trámite.** Не выдавать локальный опрос за ответ сервера; после неопределённого исхода предлагать проверить expediente, а не переотправлять.
3. **Сделать честной проверку и очистку.** PAdES-LTA и CAdES policy не должны непонятно «ломаться»; очистка обязана сообщать фактический объём и восстанавливаться после временной ошибки.
4. **Закрыть мTLS-квитанции и проверить регионы по операциям.** Начать с REG-AGE, ACCEDA, AEAT, DGT/SEPE и двух автономных городов; затем расширять матрицу, не ослабляя модель разрешений.
5. **Сделать релизный гейт для подписей и доступности.** Оптимизированный APK на Android 16 и реальном устройстве, независимые криптоэталоны, TalkBack и 200% пяти локалей, один основной путь из каталога.

## Источники и оговорки

- [Срез исходников](https://github.com/zaguzovmaksim0-hue/workspace-47/commit/c9576b371f01c35ee53fb15c4056fb6d74dd075a), [CI](https://github.com/zaguzovmaksim0-hue/workspace-47/actions/runs/47909125253), [Security scans](https://github.com/zaguzovmaksim0-hue/workspace-47/actions/runs/47909125260).
- [Cliente @firma](https://github.com/ctt-gob-es/clienteafirma); [конкретное правило PAdES upstream](https://github.com/ctt-gob-es/clienteafirma/blob/bd9254be70004be095b1251b5a4af15b9d392dd9/afirma-crypto-pdf/src/main/java/es/gob/afirma/signers/pades/PdfSessionManager.java#L140-L154); [AGE 1.9](https://administracionelectronica.gob.es/ctt/politicafirma); [ETSI EN 319 102-1, карта CAdES/XAdES/PAdES](https://www.etsi.org/deliver/etsi_en/319100_319199/31910201/01.03.01_60/en_31910201v010301p.pdf); [ETSI EN 319 142-1, PAdES](https://www.etsi.org/deliver/etsi_en/319100_319199/31914201/01.03.01_60/en_31914201v010301p.pdf); [VALIDe](https://administracionelectronica.gob.es/ctt/verPestanaGeneral.htm?idIniciativa=valide).
- [BC 1.86: определение кодирования CMS](https://github.com/bcgit/bc-java/blob/r1rv86/pkix/src/main/java/org/bouncycastle/cms/CMSSignedGenerator.java), [генератор](https://github.com/bcgit/bc-java/blob/r1rv86/pkix/src/main/java/org/bouncycastle/cms/CMSSignedDataGenerator.java), [ASN.1 SignedData](https://github.com/bcgit/bc-java/blob/r1rv86/util/src/main/java/org/bouncycastle/asn1/cms/SignedData.java).
- [Android WebStorage](https://developer.android.com/reference/android/webkit/WebStorage), [WebStorageCompat](https://developer.android.com/reference/androidx/webkit/WebStorageCompat), [исходник AndroidX WebMessageCompat](https://android.googlesource.com/platform/frameworks/support/+/ae3ba06dfa36e812fa9b0292f54b89be45065828/webkit/webkit/src/main/java/androidx/webkit/WebMessageCompat.java), [Compose: порядок семантики](https://developer.android.com/develop/ui/compose/accessibility/merging-clearing), [OpenSSL s_client](https://docs.openssl.org/3.5/man1/openssl-s_client/#options), [Go bufio](https://go.dev/src/bufio/bufio.go#L267).
- [PAG / REG-AGE](https://sede.administracion.gob.es/servicios-electronicos/registro-electronico-general-age), [AEAT](https://sede.agenciatributaria.gob.es/Sede/mi-area-personal.html), [Seguridad Social: требования AutoFirma](https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/RequisitosTecnicos/requisitos%2Bde%2Bfirma%2Belectronica/autofirma), [SEPE](https://sede.sepe.gob.es/portalSede/registro-electronico.html), [DGT](https://sede.dgt.gob.es/es/otros-tramites/verificacion-de-equipos-firmas-y-certificados/verificacion-de-mi-equipo/), [MUFACE](https://muface.sede.gob.es/), [Mi Carpeta Ciudadana](https://masinformacioncarpeta.carpetaciudadana.gob.es/infocc/preguntas-frecuentes/que-necesito-para-empezar), [архив конкурса Liceo](https://liceoespanolcervantes.educacion.es/home/-/asset_publisher/5bWrkvwcCWSV/content/convocatoria-de-personal-laboral-fijo/maximized).

**Не проверено:** реальные юридически значимые отправки и приватные данные; живые TLS/FNMT/DNIe на реальных телефонах; VALIDe/Adobe на свежесобранном APK; фактическое устройство 200% + TalkBack; холодный старт и handover в полевых условиях. Свежий зелёный push CI этого не подменяет. Никаких секретов, аккаунтов или пользовательских документов в отчёте нет.
