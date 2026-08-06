# Hướng dẫn cấu hình API để tải nhạc từ YouTube

## Vấn đề

Ứng dụng hiện tại không thể tải audio từ YouTube trực tiếp vì YouTube không cung cấp API công khai cho việc này. Bạn cần sử dụng một trong các giải pháp sau:

## Giải pháp 1: Sử dụng yt-dlp API Server (Khuyến nghị)

### Bước 1: Cài đặt yt-dlp API Server

Bạn có thể sử dụng một trong các yt-dlp API server sau:

1. **yt-dlp-server** (Python):
   ```bash
   pip install yt-dlp
   # Hoặc sử dụng FastAPI wrapper
   ```

2. **yt-dlp API Docker**:
   ```bash
   docker run -d -p 8080:8080 mikenye/yt-dlp-api
   ```

### Bước 2: Cập nhật code

Mở file `app/src/main/java/com/example/mymusic/utils/YouTubeDownloader.kt` và cập nhật:

```kotlin
// Thay đổi URL này thành URL của yt-dlp API server của bạn
private const val YT_DLP_API_BASE = "http://your-server-ip:8080/api/info?url="
```

### Bước 3: Cập nhật hàm getAudioUrlFromAPI

API response từ yt-dlp thường có format:
```json
{
  "formats": [
    {
      "format_id": "140",
      "url": "https://...",
      "acodec": "mp4a.40.2",
      ...
    }
  ]
}
```

## Giải pháp 2: Sử dụng API Service công khai

Một số API service công khai (có thể không ổn định):

1. **YouTube-DL API** (cần tự host)
2. **Các API service khác** (cần tìm và kiểm tra)

### Cách sử dụng:

Cập nhật `YT_DLP_API_BASE` trong `YouTubeDownloader.kt` với URL của API service.

## Giải pháp 3: Sử dụng Backend Server

Tạo một backend server (Node.js, Python, etc.) sử dụng yt-dlp và expose API endpoint.

### Ví dụ với Python Flask:

```python
from flask import Flask, jsonify, request
import yt_dlp

app = Flask(__name__)

@app.route('/api/youtube/info', methods=['GET'])
def get_youtube_info():
    url = request.args.get('url')
    ydl_opts = {
        'format': 'bestaudio/best',
        'quiet': True,
    }
    
    with yt_dlp.YoutubeDL(ydl_opts) as ydl:
        info = ydl.extract_info(url, download=False)
        audio_url = info.get('url')
        
    return jsonify({
        'title': info.get('title'),
        'audio_url': audio_url
    })
```

Sau đó cập nhật `YT_DLP_API_BASE` trong Android app.

## Lưu ý quan trọng

1. **Bản quyền**: Việc tải nhạc từ YouTube có thể vi phạm Terms of Service của YouTube. Hãy đảm bảo tuân thủ các quy định.

2. **API Rate Limiting**: Các API service có thể có giới hạn số lượng request.

3. **Bảo mật**: Nếu sử dụng API server riêng, hãy đảm bảo bảo mật và xác thực.

## Cấu trúc code hiện tại

File `YouTubeDownloader.kt` đã được chuẩn bị để dễ dàng tích hợp API service. Bạn chỉ cần:

1. Thay đổi `YT_DLP_API_BASE` với URL API của bạn
2. Điều chỉnh parsing JSON response nếu cần (trong hàm `getAudioUrlFromAPI`)

## Test API

Bạn có thể test API bằng cách:

```bash
curl "http://your-api-server/api/info?url=https://www.youtube.com/watch?v=VIDEO_ID"
```

Kiểm tra response format và cập nhật code parsing trong `getAudioUrlFromAPI()` nếu cần.


