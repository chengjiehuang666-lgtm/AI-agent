# Knova 桌面壳（Windows EXE）

单文件 portable：`../Knova.exe`（约 2.4MB），双击打开 1280×800 窗口，标题 Knova，
内嵌 Edge WebView2 加载服务器页面 服务器地址（knova.ini 里配置） 。
Win10/11 一般自带 WebView2 运行时；缺失时装 Microsoft Edge WebView2 Runtime。

## 改服务器地址（买域名后）
把本目录 `knova.ini` 复制到 Knova.exe 同一目录，改一行：
`url=https://你的域名/`，重启 EXE 生效。不用重新打包。
不放 ini 时用代码里写死的默认地址（main.go 的 defaultURL）。

## 重新构建（Linux 交叉编译）
```bash
cd desktop
~/go/bin/rsrc -ico knova.ico -o rsrc_windows_amd64.syso   # 嵌入图标（chengjie 选定的候选⑥：蓝紫渐变底+白色新星 Nova，源图 icon-candidates2/6-nova.png，16/32/48/64/128/256 多尺寸）
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags "-s -w -H windowsgui" -o ../Knova.exe .
```
方案：Go + jchv/go-webview2（纯 Go 无 CGo，WebView2Loader 内嵌）。
本机无 wine/mingw/rust，Tauri/Electron 交叉构建不成立，故用此方案；
前端页面未改动，壳与 frontend/ 完全独立。

## 验证状态
已验证：file 为 PE32+ executable (GUI) x86-64；默认 URL 已编入。
未实机验证：本机是 Linux 跑不了 Windows 程序，窗口/图标/页面加载需在
chengjie 的 Windows 电脑上双击确认。EXE 未做代码签名，首次运行
SmartScreen 可能提示「未知发布者」，点「更多信息 → 仍要运行」。
