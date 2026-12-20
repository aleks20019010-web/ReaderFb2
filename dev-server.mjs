import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const PORT = Number(process.env.PORT || 3000);
const ROOT_DIR = process.cwd();
const APK_PATH = path.join(ROOT_DIR, '.build-outputs', 'app-debug.apk');

const HTML = `<!doctype html>
<html lang="ru">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>NightRead — Android E-Book Reader</title>
  <style>
    :root {
      color-scheme: dark;
      --bg: #080b14;
      --card: rgba(20, 26, 44, 0.85);
      --border: rgba(148, 163, 184, 0.18);
      --text: #e2e8f0;
      --muted: #94a3b8;
      --accent: #7c9cff;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      min-height: 100vh;
      font-family: system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: radial-gradient(circle at 20% 20%, #162040 0%, var(--bg) 60%);
      color: var(--text);
      display: grid;
      place-items: center;
      padding: 24px;
    }
    main {
      width: 100%;
      max-width: 560px;
      background: var(--card);
      border: 1px solid var(--border);
      border-radius: 20px;
      padding: 32px;
      backdrop-filter: blur(12px);
    }
    h1 {
      margin: 0 0 8px;
      font-size: 28px;
      letter-spacing: -0.02em;
    }
    p {
      margin: 0 0 20px;
      color: var(--muted);
      line-height: 1.55;
    }
    .actions {
      display: flex;
      gap: 12px;
      flex-wrap: wrap;
    }
    a.button {
      display: inline-block;
      padding: 10px 18px;
      border-radius: 10px;
      background: var(--accent);
      color: #080b14;
      font-weight: 600;
      text-decoration: none;
    }
  </style>
</head>
<body>
  <main>
    <h1>NightRead</h1>
    <p>Нативное Android-приложение для чтения электронных книг (FB2, EPUB, TXT) с синхронизацией через Яндекс Диск и KaraDAV.</p>
    <div class="actions" id="actions">
      __APK_ACTION__
    </div>
  </main>
</body>
</html>`;

const server = http.createServer((req, res) => {
  const urlPath = (req.url || '/').split('?')[0];

  if (urlPath === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ ok: true }));
    return;
  }

  if (urlPath === '/download/app-debug.apk' && fs.existsSync(APK_PATH)) {
    const stat = fs.statSync(APK_PATH);
    res.writeHead(200, {
      'Content-Type': 'application/vnd.android.package-archive',
      'Content-Length': stat.size,
      'Content-Disposition': 'attachment; filename="NightRead-debug.apk"',
    });
    fs.createReadStream(APK_PATH).pipe(res);
    return;
  }

  const apkLink = fs.existsSync(APK_PATH)
    ? '<a class="button" href="/download/app-debug.apk">Скачать APK</a>'
    : '<p>Откройте проект в Android Studio или соберите через Gradle (<code>./gradlew assembleDebug</code>).</p>';

  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
  res.end(HTML.replace('__APK_ACTION__', apkLink));
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`NightRead preview server listening on http://0.0.0.0:${PORT}`);
});
