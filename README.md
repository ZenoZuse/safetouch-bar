# SafeTouch Bar

> **ภาษาไทย:**  
> แอปสำหรับมือถือและแท็บเล็ตที่หน้าจอเสียหาย สัมผัสได้เพียงบางจุด — ช่วยแสดงตำแหน่งจุดบอดที่ทัชไม่ติด และสร้างแถบเมนูนำทางที่ย้ายหลบจุดเสียให้อัตโนมัติ ช่วยให้กลับมาใช้งานต่อได้อย่างลื่นไหล ไม่ต้องคอยหมุนจอไปมา และช่วยให้มือถือที่หมุนหน้าจอไม่ได้กลับมาใช้งานได้อย่างไม่ติดขัด *(ฟรี ออฟไลน์ 100% ไม่มีโฆษณา)*

> **English:**  
> A lightweight tool for Android phones and tablets with partially broken touchscreens. It highlights untouchable dead zones and provides a smart floating navigation bar that automatically avoids broken areas — letting you keep using your device smoothly without constantly rotating the screen, even on phones that cannot rotate. *(Free, 100% offline, no ads)*

---

## Features / ฟีเจอร์หลัก

- **Interactive Dead-Zone Scanner (หน้าสแกนจุดบอดในตัว):**
  - Fullscreen immersive scanner where you rub across the screen; working areas turn green, untouchable zones stay red.
  - Control bar **auto-hides while dragging** so you can paint 100% of the screen without accidentally tapping Reset/Cancel.
  - Supports **Volume Up (`Vol+`)** to save even if most of the screen is untouchable.
  - Preserves scan progress even if the device rotates mid-scan.
- **Smart Auto-Relocating Navigation Bar with Anti-Trap Protection (แถบปุ่มเมนูย้ายหลบจุดบอดอัตโนมัติ):**
  - Provides **Back (`◀`), Home (`●`), Recents (`■`), Notification Shade (`▼`), 1-Tap Instant Rotate (`↻`), Safe-Edge Switch (`⇄`), Pin Dead-Zone Mask (`▣`), and Collapse (`−`)**.
  - Converts your dead-zone map across all 4 screen orientations (`0° / 90° / 180° / 270°`), automatically skips damaged edges when moving, and auto-escapes if a rotation turns the current edge into a dead zone.
- **Smart Keyboard Mask & Manual Pin (แสดงจุดบอดอัตโนมัติตอนพิมพ์คีย์บอร์ด + กดค้างปักหมุด):**
  - Automatically overlays a light translucent mask (~36% dark + dashed orange border) on top of the keyboard while typing so letters stay readable while broken keys are immediately visible — without reading any text or passwords (`canRetrieveWindowContent="false"`).
  - **Long-press `⊕`** (or tap `▣`) to pin/unpin the dead-zone overlay manually for Captive Portal / WebView logins.
- **Cinema / Non-Intrusive Auto-Hide Mode (โหมดดูหนัง/ไม่รบกวน):**
  - Collapses to a single subtle translucent button (`⊕`) and **hides the dead-zone mask** while watching videos or using apps.
  - Tapping `⊕` expands the navigation bar and displays the translucent dead-zone overlay together, then auto-collapses again after **4 seconds** of inactivity.
- **Smart Auto-Rotate & 1-Second Hold Lock (หมุนจออัตโนมัติ + กดค้าง 1 วิ เพื่อล็อก):**
  - Single tap on `↻` immediately rotates the screen **without permanently locking** — physically turning/tilting your device automatically resumes 4-way auto-rotation.
  - **Press & hold `↻` for 1 second** to lock the screen at the current orientation (the `↻` button highlights in **sky-blue** so you can immediately tell rotation is locked); hold `↻` for 1 second again to unlock back to auto-rotate.
- **Privacy-First & Ultra-Lightweight:**
  - **Zero `INTERNET` permission** — 100% offline, no ads, no analytics, no tracking.
  - `canRetrieveWindowContent="false"` — cannot read screen text or passwords.
  - Pure Android Framework Java (`~33 KB` APK), works on **Android 5.0 (API 21) through Android 15+**, no root required.

---

## Quick Start / วิธีใช้งานง่าย ๆ 3 ขั้นตอน

1. **Install `SafeTouchBar-v0.7.apk`** and open **SafeTouch Bar**. *(ติดตั้งไฟล์ APK แล้วเปิดแอป)*
2. Tap **1. เปิดสิทธิ์ Accessibility Service** → enable **SafeTouch Bar (Smart Nav)**. *(เปิดสิทธิ์เพื่อให้กดปุ่ม Back / Home / Recents / แจ้งเตือนได้)*
3. Tap **2. สแกนหาจุดบอดบนหน้าจอ** → rub your finger across the screen → tap **บันทึก** (or press **Volume Up**). *(ลากนิ้วระบายทั่วจอแล้วบันทึก)*

That's it! While watching videos or using apps, the bar shrinks into a single translucent `⊕` button and hides the dead-zone overlay automatically. Tap `⊕` anytime to expand the controls and reveal dead zones (auto-hides again after 4 seconds).

---

## Tested Device & Disclaimer / อุปกรณ์ที่ทดสอบจริงและข้อจำกัดความรับผิดชอบ

### Tested Hardware / เครื่องที่ใช้ทดสอบจริง
- **Device:** Sony Xperia Tablet Z LTE (`SGP321`)
- **OS:** Android `5.1.1` (Lollipop / API 22, Stock ROM `10.7.A.0.222`, **Non-root**)
- **Display:** `1920 × 1200` (240 dpi, `clearpad` touchscreen with partial dead zones)

### Disclaimer / ข้อจำกัดความรับผิดชอบ
- **ภาษาไทย:** แอปนี้ผ่านการทดสอบใช้งานจริงบนเครื่อง **Sony Xperia Tablet Z (`SGP321`, Android 5.1.1, รอมศูนย์ไม่รูต)** เพียงเครื่องเดียวเท่านั้น แม้ตัวแอปจะถูกพัฒนาให้รองรับ Android 5.0–15+ แต่การทำงานของหน้าต่างลอย (Overlay), การบังคับหมุนจอ และ Accessibility Service อาจแตกต่างกันไปในมือถือ/แท็บเล็ตแต่ละรุ่นและแต่ละยี่ห้อ **ผู้ใช้งานโปรดพิจารณาและยอมรับความเสี่ยงในการใช้งานด้วยตนเอง** *(สามารถปิด Accessibility Service หรือถอนการติดตั้งออกได้ทุกเมื่อ หากพบปัญหาบนรุ่นอื่นสามารถแจ้งเข้ามาเพื่อให้ช่วยปรับปรุงต่อได้ครับ)*
- **English:** This app has been tested on **one real device only** (**Sony Xperia Tablet Z LTE `SGP321`, Android 5.1.1, stock non-rooted ROM**). Although designed to support Android 5.0 (API 21) through Android 15+, overlay windows, forced screen rotation, and Accessibility Service behavior may vary across different manufacturers and Android versions. **Use at your own risk.** You can disable the Accessibility Service or uninstall the app at any time, and bug reports from other devices are always welcome.

---

## Requirements / ความต้องการระบบ

- Android **5.0 (Lollipop / API 21)** or higher (tested on Sony Xperia Tablet Z Android 5.1.1).
- Permissions:
  - **Accessibility Service** (only for global Back / Home / Recents / Notifications actions).
  - **Display over other apps** (`SYSTEM_ALERT_WINDOW`).

---

## How to Build / วิธีคอมไพล์จากซอร์สโค้ด

Requires JDK 17 and Android SDK (`platforms;android-34` + `build-tools;34.0.0`):

```bash
export ANDROID_SDK_ROOT=/path/to/android-sdk
bash build.sh
```

Output: `SafeTouchBar-v0.7.apk` (~35 KB, signed v1 + v2 for Android 5.0–15+ compatibility).

---

## License

Released under the [MIT License](LICENSE) — free to use, share, and modify for everyone with damaged touchscreens.
