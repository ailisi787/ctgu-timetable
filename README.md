<p align="center">
  <img src="app/src/main/res/drawable/ic_launcher_foreground.xml" width="96" alt="三大课表图标">
</p>

<h1 align="center">三大课表 · CTGU Timetable</h1>
<p align="center">面向三峡大学学生的非官方课表工具 · Android 手机 & 平板自适应</p>
<p align="center">Kotlin · Jetpack Compose · Room · MIT</p>

> 个人开源项目，非三峡大学官方应用。课表来自学校教务系统（金智 jwapp，`jwxt.ctgu.edu.cn`），
> **登录在 App 内置的教务网页里完成**，App 不接收也不保存学号密码，只保存登录后的会话 Cookie（Android Keystore 加密）。

本项目基于 [c55108504-1248/aust-timetable-android](https://github.com/c55108504-1248/aust-timetable-android)（安理课表，MIT）二次开发：保留其 Compose 时间轴、Room 数据层、调课合并与备份体系，替换为三峡大学教务的登录与数据协议。

## 已实现

- **课表**：08:00—22:00 全天时间轴周视图，一屏免滚动；重叠课程自动左右分列；实时时间指针；左右滑动切周。
- **教务网页登录**：内置 WebView 打开三峡大学教务登录页（统一身份认证），登录态与后续同步共用 Cookie。
- **调课合并**：拉取 `cxxszhxqkb.do` 个人课表后，再拉 `xsdkkc.do` 调课记录，按「原课程 + 原周次」精确替换。
- **周次换算**：三峡课表返回「周次位串 + 星期 + 节次」，App 按本校作息（1—12 节）展开成具体日期，再叠加本地调课。
- **本地数据**：Room 四表保存学期快照与个人改动；重新同步不覆盖个人调课；JSON 备份导入导出。
- **成绩**：按学期分组展示，含总 GPA、已修学分、单科学分/绩点/平时与期末分项。
- **考试**：日期、时间段、考场、座位号与倒计时。
- **空教室**：校区 → 教学楼 → 完整占用表，按上午/下午/晚上分组展示 12 节占用。
- **液态玻璃底部导航**：移植 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）的官方 `LiquidBottomTabs` 组件，支持长按拖动液滴。
- **作业（长江雨课堂）**：内嵌网页扫码登录一次后，打开「作业」页签会自动读取所有课程的作业（名称、截止时间、原页链接），按截止时间排序并显示剩余天数；网页里的「识别本页」保留为兜底。
- **教务入口**：设置在设置页，用系统浏览器打开教务网页；App 内登录流程不变。

## 第一次使用

1. 登录页点「打开教务登录」，在内置网页里完成三峡大学统一身份认证（校外可能需要 WebVPN）。
2. 检测到登录态后点「我已完成登录，同步课表」。
3. 首次同步某个学期时，App 会询问**现在是第几教学周**——学校接口不直接返回校历，需要用这个信息把周次换算成日期。填错会导致整学期日期偏移。

## 接口（已验证）

| 用途 | 接口 |
|---|---|
| 当前学期 | `/jwapp/sys/wdkb/modules/jshkcb/dqxnxq.do` |
| 个人课表 | `/jwapp/sys/wdkb/modules/xskcb/cxxszhxqkb.do` |
| 调课记录 | `/jwapp/sys/wdkb/modules/xskcb/xsdkkc.do` |
| 成绩 | `/jwapp/sys/cjcx/modules/cjcx/xscjcx.do` |
| 考试 | `/jwapp/sys/studentWdksapApp/modules/wdksap/wdksap.do` |
| 空闲教室 | `/jwapp/sys/kxjas/modules/kxjscx/cxkxjs.do` |

## 已知限制

- **作息时间**：写在 `CtguProtocol.kt` 的 `PERIOD_START/PERIOD_END`（12 节，08:00 起），学校调整作息后需要同步修改。
- **开学日期**：学校接口不返回校历，首次同步需要手填「当前第几周」；填错可在 设置 → 重新设置教学周 里修正。
- **登录态**：Cookie 过期后需要重新走一次网页登录（无法像密码登录那样自动续期）。
- **传输方式**：三峡大学教务（jwxt）目前仍使用 HTTP，会话 Cookie 只发往 jwxt.ctgu.edu.cn，且仅在该主机允许明文流量；校园网外的风险请自行评估。
- **安全校验**：三峡教务的 WAF 需要一个由课表页 JS 生成的 `_WEU` Cookie；App 会在登录后自动把课表页跑一遍来拿到它，同步时也会实时从 WebView 读取最新 Cookie。若手动把教务页面改坏，可能看到「学校安全校验未通过（HTTP 403）」，重新登录一次即可。

## 本地构建

环境要求：JDK 17+、Android SDK Platform 37、Build-Tools 36.0.0。

```powershell
.\gradlew.bat :app:assembleDebug
```

签名与发布说明见 [docs/BUILDING.md](docs/BUILDING.md)。

> 项目目录含中文时，`gradle.properties` 已设置 `android.overridePathCheck=true`。

## 免责与合规声明

- **非官方声明**：本项目为个人学习与技术交流开源作品，**非三峡大学官方应用**，与学校及其教务系统供应商无隶属或授权关系。
- **数据与隐私**：纯客户端直连，无第三方中转或统计服务器；不收集、不上传学号密码或教务数据；Cookie 仅经 Android Keystore 加密保存在本机。
- **合理使用边界**：仅限学生本人凭自有账号查询个人教务信息，**不含验证码破解、越权访问、抢课、虚拟定位或代签功能**。
- **准确性免责**：课表、成绩及考场安排请以学校官方教务系统为准。

## 致谢与许可证

- 原始项目：[c55108504-1248/aust-timetable-android](https://github.com/c55108504-1248/aust-timetable-android)（MIT）
- 三峡大学教务接口参考社区适配脚本：[ShiGuangSchedule/shiguang_warehouse](https://github.com/ShiGuangSchedule/shiguang_warehouse) 的 `resources/CTGU`
- 本项目沿用 [MIT License](LICENSE)
