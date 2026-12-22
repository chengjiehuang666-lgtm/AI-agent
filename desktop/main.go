// Knova 桌面壳：Windows 单文件 EXE，内嵌 Edge WebView2 加载服务器上的 Knova 页面。
// 服务器地址：默认写在下面 defaultURL；也可以在 EXE 同目录放 knova.ini，
// 写一行 url=https://你的域名/ 即可覆盖（买域名后改这里，不用重新打包）。
package main

import (
	"os"
	"path/filepath"
	"strings"

	webview2 "github.com/jchv/go-webview2"
)

// defaultURL 是默认服务器地址。买域名后改 knova.ini 即可，不必改代码。
const defaultURL = "http://localhost/" // 部署后改 knova.ini 指向你的服务器/域名

func serverURL() string {
	exe, err := os.Executable()
	if err == nil {
		data, err := os.ReadFile(filepath.Join(filepath.Dir(exe), "knova.ini"))
		if err == nil {
			for _, line := range strings.Split(string(data), "\n") {
				line = strings.TrimSpace(line)
				if strings.HasPrefix(line, "url=") {
					if u := strings.TrimSpace(strings.TrimPrefix(line, "url=")); u != "" {
						return u
					}
				}
			}
		}
	}
	return defaultURL
}

func main() {
	w := webview2.NewWithOptions(webview2.WebViewOptions{
		AutoFocus: true,
		WindowOptions: webview2.WindowOptions{
			Title:  "Knova",
			Width:  1280,
			Height: 800,
			IconId: 1, // 资源里的 K 字图标（rsrc 嵌入，id=1）
			Center: true,
		},
	})
	if w == nil {
		// WebView2 运行时缺失等情况：Win10/11 一般自带，缺失时需装 Microsoft Edge WebView2 Runtime。
		os.Exit(1)
	}
	defer w.Destroy()
	w.SetSize(1024, 640, webview2.HintMin)
	w.SetSize(1280, 800, webview2.HintNone)
	w.Navigate(serverURL())
	w.Run()
}
