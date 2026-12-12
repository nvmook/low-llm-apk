<div align="center">

# `>_` low-llm

**Маленький ИИ в кармане. Отвечает без интернета.**

![Android](https://img.shields.io/badge/Android-8.0%2B-56CCBA?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-C%2B%2B-181B22?style=flat-square&logo=kotlin&logoColor=white)
![Версия](https://img.shields.io/badge/версия-1.1-56CCBA?style=flat-square)
![Offline](https://img.shields.io/badge/работает-offline-181B22?style=flat-square)

[**⬇ Скачать APK**](../../releases/latest) · [Модели](https://github.com/kondrdevv/Low-LLM/releases) · [Telegram](https://t.me/lowllm)

</div>

```text
✦ low-llm
  маленький ИИ, который работает без интернета

> Какая столица Франции?
● Париж

● low-llm 0.0.6
> спроси что-нибудь
/model  /sync  /stop  /clear  /help
```

## ✨ Что умеет

- 📥 Сам скачивает модели из релизов [Low-LLM](https://github.com/kondrdevv/Low-LLM)
- 🔀 Переключает версии модели прямо в приложении
- 📴 Считает ответы на самом телефоне
- ⌨️ Терминальный интерфейс с командами в одно касание

## 🚀 Установка

1. Скачай `low-llm.apk` из [последнего релиза](../../releases/latest).
2. Разреши установку из этого источника.
3. Открой приложение по Wi-Fi и дождись загрузки моделей.

> [!NOTE]
> Модели большие: одна 0.0.6 весит 374 МБ. Держи свободными пару гигабайт.

## ⌨️ Команды

| Команда | Что делает |
|---|---|
| `/model` | выбрать модель |
| `/sync` | скачать новые релизы |
| `/stop` | прервать ответ или загрузку |
| `/clear` | очистить экран |
| `/help` | показать справку |

## 🧠 Модели

В список попадают релизы, где есть файл `.pt` и `bpe.json`. Остальные приложение пропускает.

Это крошечные учебные модели: они знают простые факты и уверенно ошибаются, особенно в арифметике. Не полагайся на ответы всерьёз.

## 🛠 Сборка

Каждый коммит в `main` запускает GitHub Actions, который собирает подписанный APK и публикует его в Releases. Номер версии растёт сам: `1.1.<номер сборки>`.

Для подписи нужны два секрета репозитория:

| Секрет | Содержимое |
|---|---|
| `KEYSTORE_B64` | ключ PKCS12 в base64, алиас `lowllm` |
| `KEYSTORE_PASSWORD` | пароль от ключа |

## 📁 Структура

```text
app/src/main/
├── java/app/lowllm/
│   ├── MainActivity.kt   интерфейс и загрузка моделей
│   ├── Model.kt          токенизатор и трансформер
│   └── Pt.kt             чтение .pt без PyTorch
└── cpp/llm.cpp           быстрое умножение матриц
```

## 🙏 Благодарности

Модели и архитектура: [kondrdevv/Low-LLM](https://github.com/kondrdevv/Low-LLM).
