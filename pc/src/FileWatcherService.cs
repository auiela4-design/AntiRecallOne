using System;
using System.Collections.Generic;
using System.IO;
using System.Threading;

namespace AntiRecallOnePC
{
    public static class WeChatDatDecoder
    {
        public static bool TryDecode(byte[] raw, out byte[] decoded, out string ext)
        {
            decoded = null;
            ext = ".jpg";
            if (raw == null || raw.Length < 12) return false;

            byte key = 0;
            bool matched = false;

            // JPEG: FF D8 FF
            byte kJpg = (byte)(raw[0] ^ 0xFF);
            if ((byte)(raw[1] ^ kJpg) == 0xD8 && (byte)(raw[2] ^ kJpg) == 0xFF)
            {
                key = kJpg;
                ext = ".jpg";
                matched = true;
            }

            // PNG: 89 50 4E 47
            if (!matched)
            {
                byte kPng = (byte)(raw[0] ^ 0x89);
                if ((byte)(raw[1] ^ kPng) == 0x50 && (byte)(raw[2] ^ kPng) == 0x4E && (byte)(raw[3] ^ kPng) == 0x47)
                {
                    key = kPng;
                    ext = ".png";
                    matched = true;
                }
            }

            // GIF: 47 49 46 38
            if (!matched)
            {
                byte kGif = (byte)(raw[0] ^ 0x47);
                if ((byte)(raw[1] ^ kGif) == 0x49 && (byte)(raw[2] ^ kGif) == 0x46 && (byte)(raw[3] ^ kGif) == 0x38)
                {
                    key = kGif;
                    ext = ".gif";
                    matched = true;
                }
            }

            // WebP: RIFF .... WEBP (52 49 46 46 ... 57 45 42 50)
            if (!matched)
            {
                byte kWebp = (byte)(raw[0] ^ 0x52);
                if ((byte)(raw[1] ^ kWebp) == 0x49 && (byte)(raw[2] ^ kWebp) == 0x46 && (byte)(raw[3] ^ kWebp) == 0x46 &&
                    (byte)(raw[8] ^ kWebp) == 0x57 && (byte)(raw[9] ^ kWebp) == 0x45)
                {
                    key = kWebp;
                    ext = ".webp";
                    matched = true;
                }
            }

            if (!matched) return false;

            decoded = new byte[raw.Length];
            if (key == 0)
            {
                Buffer.BlockCopy(raw, 0, decoded, 0, raw.Length);
            }
            else
            {
                for (int i = 0; i < raw.Length; i++)
                {
                    decoded[i] = (byte)(raw[i] ^ key);
                }
            }
            return true;
        }
    }

    public class WatchedDirectory
    {
        public string AppKey { get; set; }
        public string Path { get; set; }
        public bool IsImageOnly { get; set; }
    }

    public class FileWatcherService : IDisposable
    {
        private readonly StorageManager _storage;
        private readonly List<FileSystemWatcher> _watchers = new List<FileSystemWatcher>();
        private readonly List<WatchedDirectory> _watchedDirs = new List<WatchedDirectory>();
        private readonly HashSet<string> _recentPaths = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        private readonly object _dedupLock = new object();
        private bool _running;

        private static readonly HashSet<string> ImageExts = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"
        };

        private static readonly HashSet<string> IgnoredExts = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            ".tmp", ".crdownload", ".part", ".db", ".db-wal", ".db-shm", ".log", ".ini", ".lnk", ".lock"
        };

        public int WatchedDirectoryCount
        {
            get { return _watchedDirs.Count; }
        }

        public FileWatcherService(StorageManager storage)
        {
            _storage = storage;
        }

        public void Start()
        {
            if (_running) return;
            _running = true;
            DiscoverDirectories();

            for (int i = 0; i < _watchedDirs.Count; i++)
            {
                WatchedDirectory wd = _watchedDirs[i];
                try
                {
                    FileSystemWatcher fsw = new FileSystemWatcher(wd.Path);
                    fsw.IncludeSubdirectories = true;
                    fsw.NotifyFilter = NotifyFilters.FileName | NotifyFilters.LastWrite | NotifyFilters.Size;
                    fsw.InternalBufferSize = 32768;

                    WatchedDirectory captured = wd;
                    fsw.Created += (s, e) => QueueHandleFile(captured, e.FullPath);
                    fsw.Changed += (s, e) => QueueHandleFile(captured, e.FullPath);
                    fsw.Renamed += (s, e) => QueueHandleFile(captured, e.FullPath);
                    fsw.EnableRaisingEvents = true;
                    _watchers.Add(fsw);
                }
                catch { }
            }
        }

        public void Stop()
        {
            _running = false;
            for (int i = 0; i < _watchers.Count; i++)
            {
                try
                {
                    _watchers[i].EnableRaisingEvents = false;
                    _watchers[i].Dispose();
                }
                catch { }
            }
            _watchers.Clear();
        }

        public void Dispose()
        {
            Stop();
        }

        private void DiscoverDirectories()
        {
            _watchedDirs.Clear();
            string docs = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
            string profile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);

            // 1. WeChat PC (3.x: Documents\WeChat Files\<wxid>\FileStorage\...)
            AddWeChatDirs(Path.Combine(docs, "WeChat Files"));
            // WeChat 4.0 PC (Documents\xwechat_files\<wxid>\msg\...)
            AddWeChatDirs(Path.Combine(docs, "xwechat_files"));

            // 2. QQ PC (Legacy & QQ NT: Documents\Tencent Files\<qq>\...)
            AddQQDirs(Path.Combine(docs, "Tencent Files"));

            // 3. Downloads (for Douyin / WeChat / QQ downloaded files)
            string downloads = Path.Combine(profile, "Downloads");
            if (Directory.Exists(downloads))
            {
                _watchedDirs.Add(new WatchedDirectory { AppKey = "shared", Path = downloads, IsImageOnly = false });
            }
        }

        private void AddWeChatDirs(string root)
        {
            if (!Directory.Exists(root)) return;
            try
            {
                string[] accounts = Directory.GetDirectories(root);
                for (int i = 0; i < accounts.Length; i++)
                {
                    string acc = accounts[i];
                    string name = Path.GetFileName(acc);
                    if (string.Equals(name, "All Users", StringComparison.OrdinalIgnoreCase) ||
                        string.Equals(name, "Applet", StringComparison.OrdinalIgnoreCase))
                        continue;

                    TryAddDir("wechat", Path.Combine(acc, "FileStorage", "File"), false);
                    TryAddDir("wechat", Path.Combine(acc, "FileStorage", "Image"), true);
                    TryAddDir("wechat", Path.Combine(acc, "FileStorage", "MsgAttach"), false);
                    TryAddDir("wechat", Path.Combine(acc, "msg", "file"), false);
                    TryAddDir("wechat", Path.Combine(acc, "msg", "attach"), false);
                }
            }
            catch { }
        }

        private void AddQQDirs(string root)
        {
            if (!Directory.Exists(root)) return;
            try
            {
                string[] accounts = Directory.GetDirectories(root);
                for (int i = 0; i < accounts.Length; i++)
                {
                    string acc = accounts[i];
                    TryAddDir("qq", Path.Combine(acc, "FileRecv"), false);
                    TryAddDir("qq", Path.Combine(acc, "Image"), true);
                    TryAddDir("qq", Path.Combine(acc, "nt_qq", "nt_data", "File"), false);
                    TryAddDir("qq", Path.Combine(acc, "nt_qq", "nt_data", "Pic"), true);
                }
            }
            catch { }
        }

        private void TryAddDir(string appKey, string dirPath, bool isImageOnly)
        {
            if (Directory.Exists(dirPath))
            {
                _watchedDirs.Add(new WatchedDirectory
                {
                    AppKey = appKey,
                    Path = dirPath,
                    IsImageOnly = isImageOnly
                });
            }
        }

        private void QueueHandleFile(WatchedDirectory wd, string fullPath)
        {
            if (!_running || string.IsNullOrWhiteSpace(fullPath)) return;
            AppConfig cfg = _storage.GetConfig();
            if (!cfg.WatchLocalFiles) return;

            string ext = Path.GetExtension(fullPath) ?? "";
            if (IgnoredExts.Contains(ext)) return;

            lock (_dedupLock)
            {
                if (_recentPaths.Contains(fullPath)) return;
                if (_recentPaths.Count > 1000) _recentPaths.Clear();
                _recentPaths.Add(fullPath);
            }

            ThreadPool.QueueUserWorkItem(_ => ProcessFileWithRetry(wd, fullPath));
        }

        private void ProcessFileWithRetry(WatchedDirectory wd, string fullPath)
        {
            // Wait briefly for the messaging app to finish flushing the file
            for (int attempt = 0; attempt < 4; attempt++)
            {
                Thread.Sleep(attempt == 0 ? 450 : 800);
                if (!File.Exists(fullPath)) return;

                try
                {
                    FileInfo fi = new FileInfo(fullPath);
                    if (fi.Length == 0) continue;
                    if (fi.Length > 25L * 1024L * 1024L) return;

                    string ext = (fi.Extension ?? "").ToLowerInvariant();
                    if (ext == ".dat" && wd.AppKey == "wechat")
                    {
                        byte[] raw = File.ReadAllBytes(fullPath);
                        byte[] decoded;
                        string imgExt;
                        if (WeChatDatDecoder.TryDecode(raw, out decoded, out imgExt))
                        {
                            string baseName = Path.GetFileNameWithoutExtension(fi.Name) + imgExt;
                            _storage.StageMediaCandidate("wechat", "image", baseName, decoded, null);
                        }
                        return;
                    }

                    if (ImageExts.Contains(ext))
                    {
                        _storage.StageMediaCandidate(wd.AppKey, "image", fi.Name, null, fullPath);
                        return;
                    }

                    if (!wd.IsImageOnly)
                    {
                        _storage.StageMediaCandidate(wd.AppKey, "file", fi.Name, null, fullPath);
                        return;
                    }
                    return;
                }
                catch (IOException)
                {
                    // File still locked by writer, retry
                }
                catch
                {
                    return;
                }
            }
        }

        public string FindRecentFileByName(string appKey, string targetFilename)
        {
            if (string.IsNullOrWhiteSpace(targetFilename)) return null;
            DateTime cutoff = DateTime.UtcNow.AddMinutes(-15);

            for (int i = 0; i < _watchedDirs.Count; i++)
            {
                WatchedDirectory wd = _watchedDirs[i];
                if (wd.AppKey != appKey && wd.AppKey != "shared") continue;
                try
                {
                    string[] matches = Directory.GetFiles(wd.Path, "*" + Path.GetExtension(targetFilename), SearchOption.AllDirectories);
                    for (int j = 0; j < matches.Length; j++)
                    {
                        FileInfo fi = new FileInfo(matches[j]);
                        if (fi.LastWriteTimeUtc < cutoff) continue;
                        if (string.Equals(fi.Name, targetFilename, StringComparison.OrdinalIgnoreCase) ||
                            fi.Name.IndexOf(Path.GetFileNameWithoutExtension(targetFilename), StringComparison.OrdinalIgnoreCase) >= 0)
                        {
                            return fi.FullName;
                        }
                    }
                }
                catch { }
            }
            return null;
        }
    }
}
