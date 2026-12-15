# wear-pointer

**把圓形的 Wear OS 手錶變成不用看的空中滑鼠。內建免安裝的標準藍牙滑鼠（`BT HID`），也有 240 Hz 的桌面常駐程式（`BLE APP`）和完整的開發者 CLI，支援 Linux（Hyprland / uinput）、macOS 和 Windows。沒有手錶的話，Android 手機或平板也能當指標。**

[English](README.md) · 繁體中文

> 這份是精簡版。完整的細節、數據和現況表以[英文 README](README.md) 為準，兩邊不一致時看英文版。
> 主要的程式庫和 issue 在 GitLab：https://gitlab.com/aa22396584/wear-pointer
> 下載：https://gitlab.com/aa22396584/wear-pointer/-/releases
> 手錶 App：[Google Play（付費支持，非必要）](https://play.google.com/store/apps/details?id=dev.wearpointer.app) · [免費的簽章 APK](https://gitlab.com/aa22396584/wear-pointer/-/releases)

[![wear-pointer 示範：Wear OS 手錶和 Hyprland 同步畫面](docs/assets/demo-preview.gif)](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-16x9-zh.mp4)

示範影片（1080p）：[16:9](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-16x9-zh.mp4) · [9:16](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/demo-9x16-zh.mp4) · [Android 版 16:9](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-16x9-zh.mp4) · [Android 版 9:16](https://gitlab.com/aa22396584/wear-pointer/-/raw/main/docs/assets/android-demo-9x16-zh.mp4)。Android 版是在模擬器上錄的，不是實機。

## 這是什麼

在實體 **Samsung Galaxy Watch7（`SM-L310`，Wear OS 6 / Android 16）** 上驗證過。兩種連線方式，三種指標模式，可以隨時切換：

- **`LASER`**：絕對瞄準，手錶指哪裡游標就到哪裡。瞄準模型移植自 [WatchPointer](https://github.com/umarz317/WatchPointer)（Umar Afzal，MIT）。
- **`AIR`**：相對移動的陀螺儀空中滑鼠，Pause 當離合器用，像把滑鼠拿起來。
- **`TOUCH`**：把錶面當觸控板，點一下是左鍵，按住 350 ms 是拖曳。

## 我該用哪種連線

指標裝置是 Wear OS 手錶（Wear OS 4 以上）或 Android 手機、平板（Android 13 以上，要有陀螺儀）。連線方式在 App 的 Settings 裡的 **Link** 選。

| | `BT HID` | `BLE APP`（預設） |
| --- | --- | --- |
| 電腦上要裝什麼 | 不用裝 | Menu Bar / 系統匣常駐程式，或 CLI |
| 可以連的對象 | 能配對藍牙滑鼠的都行：macOS、Windows、Linux、iPadOS、Android、智慧電視 | Apple silicon 的 macOS（`.dmg`）、Windows 11 x86_64（`.zip`）、Hyprland 上的 Linux x86_64（`.tar.gz`，glibc 2.35 以上；其他桌面環境要自己從原始碼編 `uinput` 後端） |
| 游標 | 對方系統自己的滑鼠游標，手錶或手機送相對位移 | 桌面端 240 Hz 的游標迴圈，用螢幕座標 |
| `LASER` | 在手錶上對一個虛擬的 1920×1080 螢幕瞄準，再轉成相對位移送出 | 對真實的螢幕配置瞄準，多螢幕可以用 **Target Display** 指定 |
| 電腦上的額外功能 | 沒有 | 電量、Pause、Re-center、覆寫模式和 DPI、錄製和重播 |
| 實機驗證 | 手機 App 在 Galaxy Tab S9 上連 Galaxy Note9；其餘看英文版的 [Current status](README.md#current-status) | Watch7 連 Omarchy、Windows 11、macOS（[紀錄](docs/evidence/README.md)） |

什麼都不想裝就用 `BT HID`。要在指定螢幕上用 `LASER`、要簡報、或想要系統匣的控制項，就用 `BLE APP`。

## 快速開始

### 方式 A：電腦不用裝東西（`BT HID` 藍牙滑鼠）

1. 在手錶上裝 **Wear Pointer**：[Google Play](https://play.google.com/store/apps/details?id=dev.wearpointer.app)，或下載[免費的簽章 APK](https://gitlab.com/aa22396584/wear-pointer/-/releases/v0.4.0)（`wear-pointer-v0.4.0-wearos.apk`）。
2. 在手錶上打開 App，點最上面的狀態膠囊（`100HZ · 1600 DPI`）進 Settings，捲到 **Link** 選 **`BT HID`**，再點 **`Pair PC`**。
3. 在電腦、iPad、Android 手機平板或電視的**藍牙設定**裡配對手錶，跟配對一般藍牙滑鼠一樣。
4. 動手腕或在錶面上滑就能用：三種模式、左右鍵、按住拖曳、錶圈捲動、即時調 DPI（`400–3200`）。

0.4.0 起手錶會記住上次連上的主機，App 啟動、重新打開、斷線後都會自己連回去（2、5、10、30、60 秒後各試一次，之後停下來等你再開 App）。要換一台電腦：先在目前那台中斷連線（或點 Stop），再點 **`Pair PC`**，手錶會有兩分鐘可以被搜尋到，這段時間不會去連舊主機。

### 方式 B：240 Hz 桌面常駐程式（`BLE APP`）

從 [GitLab Releases](https://gitlab.com/aa22396584/wear-pointer/-/releases) 下載對應系統的檔案，手錶維持在 **`BLE APP`**（預設）：

- **macOS（`WearPointer-v0.4.0-aarch64-macos.dmg`）**：打開 `.dmg`，把 **`WearPointer.app`** 拖進 **`Applications`** 後執行，選單列右上角會出現準星圖示。照提示允許**藍牙**和**輔助使用**。瀏覽器下載的要先清一次隔離標記：`xattr -dr com.apple.quarantine /Applications/WearPointer.app`。
- **Windows 11（`wear-pointer-v0.4.0-x86_64-windows.zip`）**：解壓縮後點兩下 **`WearPointer.exe`**（不會跳黑色主控台視窗），在右下角系統匣的準星圖示上按右鍵操作。
- **Linux / Omarchy（`wear-pointer-v0.4.0-x86_64-linux.tar.gz`）**：解壓縮後跑 `./install-linux.sh`（不用 `sudo`），會裝到 `~/.local/bin` 並啟用 `systemd --user` 服務。移除用 `./install-linux.sh --uninstall`。

從 v0.4.0 起，錶圈順時針轉在每個桌面上都是往下捲，跟手錶自己的清單一樣。v0.3.1 以前在 macOS、Windows 和 Linux `uinput` 上是往上捲。

多螢幕（並排、上下、混合 HiDPI、負座標）在三個系統上都能用。`LASER` 的目標螢幕可以在 **Target Display** 或 CLI 的 `--display` 選：`auto`（預設，跟著游標所在的螢幕）、指定一個螢幕、或 `all` 把全部螢幕當成一張畫布。

## 操作

手錶上：

| 操作 | 作用 |
| --- | --- |
| 點一下觸控區 | 左鍵 |
| 按住觸控區 350 ms | 拖曳（放開才放左鍵） |
| **Right** | 右鍵 |
| **Center** | 把游標放回螢幕中央；先把手錶 12 點鐘方向對準螢幕 |
| **Pause** / **Resume** | 暫停和恢復瞄準；在 `AIR` 模式當離合器用 |
| 錶圈或錶冠 | 捲動；在 Settings 畫面是調 DPI |
| 最上面的狀態膠囊 | 進 Settings：**Link**、模式、DPI、Telemetry |
| **Stop** / **Start** | 結束或開始整個連線：感測器、藍牙和喚醒鎖 |

手機或平板上：點一下是左鍵，按住是拖曳，兩指點一下是右鍵，觸控區旁邊的長條用來捲動。**Volume keys as mouse buttons** 開著的時候（預設開），音量上是左鍵（按住可拖曳），音量下是右鍵。`LASER` 和 `AIR` 模式下像拿電視遙控器一樣拿，螢幕朝上，用 App 標綠色橫條的那一邊瞄準。

## 疑難排解

- **系統匣顯示「Not found: set the watch/phone link to BLE APP」**：手錶或手機在 `BT HID` 模式，或 App 沒開。常駐程式只在 `BLE APP` 模式下連線。
- **macOS 連上了但游標不動**：`WearPointer.app` 要同時有**藍牙**和**輔助使用**權限，可以從選單裡的 **Grant Accessibility Permission…** 開。
- **Linux 找不到介面卡或掃不到裝置**：BlueZ 要在跑，使用者要有權限開介面卡（多數發行版是 `bluetooth` 群組）。有多張介面卡時用 `--adapter hci1` 指定。
- **Linux 的合成器沒有 `zwlr_virtual_pointer_v1`**：Hyprland 後端靠它。改用 `--features uinput` 編譯，再用 `--backend uinput` 執行（要能寫 `/dev/uinput`）。這個後端是相對移動，`LASER` 的手感不如 Hyprland。
- **把手錶拿在手上當遙控器時，感測器更新率掉下來**：手錶離開手腕時，配戴偵測可能會暫停感測器。戴回手腕再試。
- **暫停或長時間沒動之後游標偏了**：對著螢幕中央按 **Center**。
- **`BT HID` 一直連回舊電腦**：在舊電腦上中斷連線（或點 **Stop**），再點 **Pair PC**。
- **先確認連線再懷疑游標**：`./wear-pointer --debug --backend log` 每秒印一次封包率、掉包和相對延遲，不會動游標。
- **常駐程式的記錄檔**：macOS 在 `~/Library/Logs/WearPointer.log`，Windows 在 `%LOCALAPPDATA%\WearPointer\wear-pointer.log`，Linux 在 `~/.local/state/wear-pointer/wear-pointer.log`。手錶端用 `adb logcat -s wear-pointer`。

## 安全和隱私

- 兩個 Android App 都沒有要 `INTERNET` 權限，資料只走藍牙。隱私權政策在 [public/privacy.html](public/privacy.html)。
- 兩種連線都只傳指標位移、按鍵和捲動，`BLE APP` 另外傳模式、DPI 和手錶的統計數字。都沒有鍵盤通道。
- `BT HID` 用的是主機本身的藍牙配對。
- `BLE APP` 沒有配對也沒有驗證身分，GATT 特徵值不要求加密。接收端掃描時，藍牙範圍內有人廣播同一個服務 UUID，就有可能移動你的游標和點擊。`--device MATCH`（位址、UUID 或名稱的一部分）可以限制接收端只接受哪一台，但名稱和位址都能被複製，所以它是過濾，不是驗證。不用的時候把接收端關掉。
- 回報安全性問題請看 [SECURITY.md](SECURITY.md)。

## 開發者 CLI

每個發行檔裡都有完整的 `wear-pointer` CLI：

```bash
./wear-pointer --list-displays          # 列出偵測到的螢幕配置
./wear-pointer --debug --backend log    # 只檢查連線，不動游標
./wear-pointer --debug                  # 在終端機跑 240 Hz 游標迴圈
```

所有參數見[英文 README](README.md#developer--terminal-cli-wear-pointer)。

## 從原始碼建置

桌面接收端（Rust 1.89 以上；Linux 要先裝 `libdbus-1-dev` 和 `pkg-config`）：

```bash
cd receiver
cargo test
cargo build -p wear-pointer --release --bins
# Linux 的相對移動 uinput 後端（選用）：
cargo build -p wear-pointer --release --features uinput --bins
```

手錶和手機 App（JDK 17 以上，Android SDK 要有 `platforms;android-35` 和 `platforms;android-36`）：

```bash
cd wearos
export ANDROID_HOME="$HOME/android-sdk"
./gradlew :app:assembleDebug :phone:assembleDebug :shared:testDebugUnitTest
```

程式庫裡沒有簽章金鑰。

## 專案結構

| 路徑 | 內容 |
| --- | --- |
| `wearos/` | Kotlin / Jetpack Compose。`app` 是手錶 App，`phone` 是手機和平板 App，`shared` 是兩邊共用的感測、瞄準、協定和藍牙程式碼與測試，`probe` 是測試用的 BLE central。 |
| `protocol/` | 協定 v1：UUID、封包格式、測試向量（[SPEC.md](protocol/SPEC.md)）。 |
| `receiver/` | Rust workspace：`core`、`bluetooth`、`platform`、`wear-pointer`（CLI 和常駐程式）。 |
| `tools/` | 打包、安裝和測試腳本，商店素材和宣傳影片專案。 |
| `docs/` | 架構、實機驗證清單、驗收數據、實機紀錄、發行流程。 |

## 現況

哪些在實機上跑過、哪些只在模擬器或單元測試驗過，都列在英文版的 [Current status](README.md#current-status) 表裡。實機量到的數字和原始記錄在 [docs/acceptance-metrics.md](docs/acceptance-metrics.md) 和 [docs/evidence/](docs/evidence/README.md)。

## 相關專案

- [WatchPointer](https://github.com/umarz317/WatchPointer)（MIT）：Apple Watch 對 Mac，這裡的 `LASER` 瞄準模型移植自它。
- [WearMouse](https://github.com/ginkage/wearmouse)（Apache-2.0）：把 Wear OS 手錶當藍牙 HID 滑鼠和鍵盤。
- [SmartMouse](https://github.com/VirtCode/SmartMouse)（GPL-3.0）：把 Android 手機放在桌上移動，當藍牙 HID 滑鼠。

## 參與和授權

送 merge request 之前要跑的檢查在 [CONTRIBUTING.md](CONTRIBUTING.md)，各版本的變更在 [CHANGELOG.md](CHANGELOG.md)。

MIT 授權，見 [LICENSE](LICENSE)。WatchPointer 的 MIT 聲明在 [NOTICE](NOTICE)。
