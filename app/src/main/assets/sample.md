# ReadMarkdown 渲染预览

这个文档用来检查排版与代码高亮的实际效果：**粗体**、*斜体*、~~删除线~~、`行内代码`、[链接](https://example.com)。

## 标题层级

### 三级标题

#### 四级标题

段落之间的间距、行高、以及中文标点挤压，都在 CSS 里统一控制。

## Java

```java
public final class UserService {

    private static final int MAX_RETRY = 3;

    private final Map<String, User> cache = new ConcurrentHashMap<>();

    // 按 id 查询用户，失败重试
    public User findById(String id) throws IOException {
        for (int i = 0; i < MAX_RETRY; i++) {
            User user = cache.get(id);
            if (user != null) {
                return user;
            }
        }
        throw new IOException("user not found: " + id);
    }
}
```

## JSON

```json
{
  "name": "ReadMarkdown",
  "version": "0.3.0",
  "minSdk": 24,
  "features": ["dark-mode", "syntax-highlight", "saf"],
  "author": {
    "name": "gato",
    "email": null
  }
}
```

## Kotlin

```kotlin
data class Document(val title: String, val content: String)

fun render(webView: WebView, markdown: String) {
    val script = "window.renderMarkdown(${JSONObject.quote(markdown)});"
    webView.evaluateJavascript(script) { result ->
        Log.d("Reader", "rendered: $result")
    }
}
```

## C++

```cpp
#include <vector>
#include <string>

template <typename T>
T clamp(T value, T low, T high) {
    if (value < low) return low;
    if (value > high) return high;
    return value;
}

int main() {
    std::vector<int> data{1, 2, 3, 4, 5};
    for (const auto& item : data) {
        std::cout << clamp(item, 2, 4) << std::endl;
    }
    return 0;
}
```

## Python

```python
def fibonacci(n: int) -> list[int]:
    """返回前 n 个斐波那契数"""
    result = []
    a, b = 0, 1
    for _ in range(n):
        result.append(a)
        a, b = b, a + b
    return result
```

## Shell

```bash
#!/usr/bin/env bash
set -euo pipefail

for file in ./docs/*.md; do
  echo "rendering ${file}"
done
```

## SQL

```sql
SELECT u.id, u.name, COUNT(p.id) AS posts
FROM users u
LEFT JOIN posts p ON p.user_id = u.id
WHERE u.created_at > '2026-01-01'
GROUP BY u.id, u.name
HAVING COUNT(p.id) > 0
ORDER BY posts DESC
LIMIT 20;
```

## Mermaid 图表

代码块标成 `mermaid` 就会画成图；右上角可以在图和源码之间切换，点「放大」能全屏看细节。

```mermaid
graph TD
    A[启动应用] --> B{是否有文件}
    B -->|有| C[渲染 Markdown]
    B -->|没有| D[显示示例文档]
    C --> E[结束]
    D --> E
```

## 表格

| 功能 | 状态 | 说明 |
| --- | --- | --- |
| 深色 / 浅色 | 已完成 | 侧边栏底部切换，会记住选择 |
| 最近打开 | 已完成 | 只存文件地址，文件没了会提示移除 |
| 代码高亮 | 已完成 | highlight.js，覆盖几十种语言 |
| 表格渲染 | 已完成 | 窄屏横向滚动，可放大全屏看 |
| Mermaid 渲染 | 已完成 | 自动画成图表，可切源码 |

## 引用

> 阅读器的核心只有一句话：把 Markdown 文本变成用户能舒服读的排版。
>
> 其余都是围绕这句话的工程细节。

## 列表

1. 打开应用，看到这篇示例
2. 点右上角图标选一个 `.md` 文件
3. 阅读
4. 点左上角三个横线，找回最近打开过的文件

- 不需要申请存储权限
- 文件在后台线程读取
- 代码块右上角可以一键复制

- [x] 深色主题
- [x] 浅色主题
- [x] 最近打开
- [x] 代码高亮
- [x] Mermaid 图形渲染

---

## 超长行（测试横向滚动）

```json
{"id":"550e8400-e29b-41d4-a716-446655440000","type":"markdown","attributes":{"title":"一个非常非常长的单行 JSON，用来验证代码块是否可以横向滚动而不会把页面撑破","tags":["android","markdown","reader"],"createdAt":"2026-12-13T00:00:00+08:00","updatedAt":"2026-12-13T00:00:00+08:00"}}
```
