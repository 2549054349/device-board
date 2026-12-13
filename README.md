# 设备看板 · Device Board

一个把安卓设备信息摊开来看的小工具：11 组、100 多项，从 CPU 到传感器，从电池到网络。

## 功能

- **核心**：型号、品牌、Android 版本、安全补丁、内核、ABI、CPU 核心数与频率、开机时长
- **内存**：总容量、可用、低内存阈值、是否低内存设备
- **存储**：内部存储总量/可用、各分区
- **电池**：电量、状态、健康度、温度、电压、充电方式
- **屏幕**：分辨率、密度、刷新率、HDR 能力、尺寸英寸
- **相机**：各摄像头分辨率、光圈、焦距、闪光灯
- **传感器**：型号、厂商、量程、功耗
- **网络**：Wi-Fi SSID、信号、IPv4/IPv6、移动网络类型、运营商、MCC/MNC
- **系统特征**：是否 root、是否模拟器、WebView 版本、SELinux 状态
- **Shizuku 增强**：授权后可读设备序列号等普通应用拿不到的字段
- 一键复制全部信息为文本

## 关于权限

只声明了三个：`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`。前两个用于读取网络状态，`ACCESS_WIFI_STATE` 用于读取 Wi-Fi 信息。应用不发起任何网络请求。

## 关于 IP 读取

Android 上取本机 IP 没有一条通用路径，这里做了三层兜底：`WifiManager` → `NetworkInterface` 遍历 → `LinkProperties`，任一层拿到就用。这是 v1.4 修掉「IP 显示为空」的做法。

## 技术栈

- 纯 Java，单 Activity
- `androidx` 仅因 Shizuku SDK 需要（`dev.rikka.shizuku:api:13.1.5` + `provider:13.1.5`）
- `compileSdk 35` / `minSdk 24`（Shizuku 依赖要求）

## 构建

```bash
gradle assembleDebug
```

版本号由根目录 `version.properties` 的 `code` / `name` 控制：每出一次真正的包 `name` +0.1（满 .9 进位），`code = 主版本×10 + 次版本`，打包脚本自动递增。当前为 v1.8（code 18）。

## 版本记录

| 版本 | 变化 |
|---|---|
| v1.0 | 首个版本，基础信息 |
| v1.1 | 扩展到 11 组 100+ 项 |
| v1.2 | 修启动闪退（补 `ACCESS_WIFI_STATE`）；引入版本自增 |
| v1.3 | 接入 Shizuku，读取受限设备标识 |
| v1.4 | 修 IP 读不到：三层取 IP + 补 `INTERNET` 权限 |
| v1.5 | 修三处：冷启动复制时 `data` 为空导致 NPE、连点刷新旧结果覆盖新结果（加序号）、Android 14 注册电池广播需显式导出标志 |

## License

MIT