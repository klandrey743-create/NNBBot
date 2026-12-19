# Семантическая карта мини-карты Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** Добавить проверяемые слои UNKNOWN / EXPLORED / VISIBLE и самостоятельную визуализацию карты бота в диагностическую сессию.

**Architecture:** Extractor формирует бинарные маски исследованной геометрии и текущей видимости. ExplorationMap накапливает первую и заменяет вторую на каждом подтверждённом кадре. DiagnosticVisualizer сохраняет отдельный PNG-снимок фиксированного viewport.

**Tech Stack:** Kotlin, Android Bitmap/Canvas, OpenCV 4.14.0, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-19-minimap-semantic-bot-map-design.md`

## Global Constraints
- OBSERVE-only; не выполнять игровые касания.
- Не заявлять глобальную карту; `world_map_ready=false`.
- Обновлять память только по подтверждённому присутствию мини-карты.
- Не менять существующий формат `mask_rows` без необходимости; новые слои добавлять совместимо.

## Review Focus
- Неверный формат/размер строк маски не меняет состояние.
- Видимая маска с единицами вне геометрической маски отвергается.
- Пустая видимая маска означает отсутствие подтверждённой видимости, а не удаление исследованной геометрии.
- Повторный кадр не увеличивает число занятых ячеек.
- Кадры ABSENT/UNKNOWN не стирают текущую карту.

---

### Task 1: Тесты семантического накопления

**Files:**
- Modify: `app/src/test/java/com/nbbot/ExplorationMapTest.kt`

**Interfaces:**
- Consumes: текущий `ExplorationMap.observe(Map<String, Any?>)`.
- Produces: зафиксированное ожидаемое поведение полей `visible_mask_rows` и `state_rows`.

- [x] Добавить тесты: explored union сохраняется; visible заменяется последним подтверждённым кадром; visible вне explored отвергается; неподтверждённый кадр не меняет state.
- [x] Запустить unit tests и убедиться, что новые тесты падают по отсутствующим полям/поведению.
- [x] Зафиксировать тестовый RED-коммит.

### Task 2: Генерация маски текущей видимости

**Files:**
- Modify: `app/src/main/java/com/nbbot/MinimapGeometryExtractor.kt`
- Test: `app/src/test/java/com/nbbot/MinimapGeometryExtractorTest.kt` (если чистая функция может быть выделена без Android runtime)

**Interfaces:**
- Produces: `visible_mask_rows: List<String>`, строгое подмножество `explored_mask_rows`.

- [x] Сохранить coverage-карту до бинаризации.
- [x] Для каждой ячейки сетки вычислить отношение ярких пикселей к пикселям геометрического кандидата.
- [x] Использовать консервативный порог 0.50 как начальную гипотезу, вынести в именованную константу.
- [x] При отсутствии геометрии вернуть пустую видимую маску.
- [x] Запустить unit tests и CI.

### Task 3: Семантическая память и независимая карта

**Files:**
- Modify: `app/src/main/java/com/nbbot/BotEngine.kt`
- Modify: `app/src/main/java/com/nbbot/DiagnosticVisualizer.kt`
- Modify: `app/src/test/java/com/nbbot/ExplorationMapTest.kt`
- Keep existing path-resolution tests in `DiagnosticVisualizerTest.kt`; do not add Robolectric solely for Bitmap drawing in this iteration.

**Interfaces:**
- `ExplorationMap.summary()` добавляет `state_rows` со значениями U/E/V; существующие `mask_rows`, счётчики и fail-closed сохраняются.
- DiagnosticVisualizer сохраняет `frames/bot_map/map_state.png` (фиксированное окно) и добавляет ссылку/легенду в результат и JSON.

- [x] Хранить explored как union, visible как слой последнего валидного кадра.
- [x] Не принимать visible, если она выходит за explored.
- [x] Отрисовать UNKNOWN / EXPLORED / VISIBLE отдельными цветами с легендой.
- [x] Проверить, что артефакт сохраняется только после валидной обработки и не заменяет исходный crop/overlay.
- [x] Запустить полный CI; открыть PR, не сливать в main.

### Task 4: Проверка результата и документация

**Files:**
- Modify: `docs/PROJECT_HANDOFF_AND_ROADMAP.md`
- Create: `docs/IMPLEMENTATION_STATUS.md` (только если файл уже есть — обновить его вместо создания)
- Modify: дизайн/план при необходимости.

- [x] Проверить CI workflow и фактический результат.
- [x] Обновить handoff: что реализовано и какие ограничения остались.
- [x] Самостоятельно проверить diff на соответствие дизайну.
- [x] Создать PR в main. Не заявлять проверку на физическом устройстве.


## Execution notes / rulings

- RED was observed for the three new ExplorationMap semantic tests (state layer absent, visible-subset validation absent, and unconfirmed-frame behavior not represented).
- RED was observed for the new classifier test because `MinimapSemanticClassifier` did not yet exist.
- One classifier assertion was corrected after the first GREEN attempt: the expected row omitted an explored, bright cell at x=3. The implementation correctly marked it visible.
- No Robolectric dependency was added. Android Canvas/Bitmap output is compiled by CI; actual PNG appearance remains a device-diagnostic verification item.
- Registration, player tracking, walkability, route planning, and device verification remain explicitly out of scope.


### Task 5: Корректные метаданные экспорта карты

**Files:**
- Modify: `app/src/main/java/com/nbbot/DiagnosticExporter.kt`
- Create: `app/src/test/java/com/nbbot/DiagnosticExporterTest.kt`

- [x] Добавить отчётные поля наличия/пути `map_state.png` и статуса регистрации фиксированного viewport.
- [x] Отделить per-frame overlay от session-level map snapshot в `report.json`.
- [x] Проверить сценарии наличия и отсутствия PNG unit-тестами.
- [x] Повторно запустить unit tests, lint и debug APK build (CI run #180 — success).

