# Сборка Android APK «Слесарь PRO» (без установки Android Studio)

Этот репозиторий содержит конфигурацию Capacitor + GitHub Actions, которая автоматически собирает установочный `.apk` в облаке GitHub за 2–3 минуты.

## Как получить готовый `.apk` за 4 шага
1. Откройте репозиторий `Ispavednik/Slesar-PRO` (или используйте свой форк с настроенным `.github/workflows/build-apk.yml`).
2. Откройте вкладку **Actions** в репозитории и дождись зелёной галочки у задачи **Build Android APK** (или запустите её вручную кнопкой **Run workflow**).
3. Внутри завершённой задачи пролистай вниз до блока **Artifacts** и скачай `tehnolog-ceh-debug-apk`.
4. Распакуй `app-debug.apk` на Android-смартфоне и установи (разрешив установку из неизвестных источников).

## Локальная сборка (если установлен Android Studio)
```bash
npm install
npx cap add android
npx cap sync android
cd android && ./gradlew assembleDebug
```
Готовый файл появится в `android/app/build/outputs/apk/debug/app-debug.apk`.
