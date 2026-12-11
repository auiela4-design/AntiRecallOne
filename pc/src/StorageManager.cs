using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Web.Script.Serialization;

namespace AntiRecallOnePC
{
    public class StagingStats
    {
        public int StagedMessageCount { get; set; }
        public int StagedFileCount { get; set; }
        public long StagedBytes { get; set; }
        public int RecalledCount { get; set; }
    }

    public class StorageManager
    {
        private readonly object _sync = new object();
        private readonly string _rootDir;
        private readonly string _stagingDir;
        private readonly string _recalledDir;
        private readonly string _dataDir;
        private readonly string _recordsPath;
        private readonly string _configPath;
        private readonly JavaScriptSerializer _json;

        private readonly List<StagedMessage> _stagedMessages = new List<StagedMessage>();
        private readonly List<RecallRecord> _recalledRecords = new List<RecallRecord>();
        private AppConfig _config = new AppConfig();

        public event Action<RecallRecord> OnRecallCaptured;

        public string RootDir { get { return _rootDir; } }
        public string StagingDir { get { return _stagingDir; } }
        public string RecalledDir { get { return _recalledDir; } }

        public StorageManager(string customRootDir)
        {
            if (string.IsNullOrWhiteSpace(customRootDir))
            {
                string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
                _rootDir = Path.Combine(localAppData, "AntiRecallOnePC");
            }
            else
            {
                _rootDir = customRootDir;
            }

            _stagingDir = Path.Combine(_rootDir, "staging");
            _recalledDir = Path.Combine(_rootDir, "recalled");
            _dataDir = Path.Combine(_rootDir, "data");
            _recordsPath = Path.Combine(_dataDir, "records.json");
            _configPath = Path.Combine(_dataDir, "config.json");

            _json = new JavaScriptSerializer();
            _json.MaxJsonLength = 64 * 1024 * 1024;

            Directory.CreateDirectory(_stagingDir);
            Directory.CreateDirectory(_recalledDir);
            Directory.CreateDirectory(_dataDir);

            LoadConfig();
            LoadRecords();
            PurgeExpiredStaging();
        }

        public AppConfig GetConfig()
        {
            lock (_sync)
            {
                return new AppConfig
                {
                    MonitorWeChat = _config.MonitorWeChat,
                    MonitorQQ = _config.MonitorQQ,
                    MonitorDouyin = _config.MonitorDouyin,
                    CaptureSelfRecall = _config.CaptureSelfRecall,
                    ShowFloatingToast = _config.ShowFloatingToast,
                    WatchLocalFiles = _config.WatchLocalFiles,
                    MinimizeToTrayOnClose = _config.MinimizeToTrayOnClose,
                    StagingTtlSeconds = _config.StagingTtlSeconds,
                    StagingMaxMb = _config.StagingMaxMb
                };
            }
        }

        public void SaveConfig(AppConfig cfg)
        {
            if (cfg == null) return;
            lock (_sync)
            {
                _config = cfg;
                try
                {
                    string json = _json.Serialize(_config);
                    File.WriteAllText(_configPath, json, Encoding.UTF8);
                }
                catch { }
            }
        }

        private void LoadConfig()
        {
            lock (_sync)
            {
                try
                {
                    if (File.Exists(_configPath))
                    {
                        string text = File.ReadAllText(_configPath, Encoding.UTF8);
                        AppConfig loaded = _json.Deserialize<AppConfig>(text);
                        if (loaded != null) _config = loaded;
                    }
                }
                catch { }
            }
        }

        private void LoadRecords()
        {
            lock (_sync)
            {
                _recalledRecords.Clear();
                try
                {
                    if (File.Exists(_recordsPath))
                    {
                        string text = File.ReadAllText(_recordsPath, Encoding.UTF8);
                        List<RecallRecord> loaded = _json.Deserialize<List<RecallRecord>>(text);
                        if (loaded != null)
                        {
                            _recalledRecords.AddRange(loaded);
                        }
                    }
                }
                catch { }
            }
        }

        private void SaveRecordsLocked()
        {
            try
            {
                string tmp = _recordsPath + ".tmp";
                string json = _json.Serialize(_recalledRecords);
                File.WriteAllText(tmp, json, Encoding.UTF8);
                if (File.Exists(_recordsPath))
                {
                    File.Delete(_recordsPath);
                }
                File.Move(tmp, _recordsPath);
            }
            catch { }
        }

        public List<RecallRecord> GetRecords(string appFilter, bool mediaOnly, string searchQuery)
        {
            lock (_sync)
            {
                IEnumerable<RecallRecord> query = _recalledRecords;
                if (!string.IsNullOrEmpty(appFilter) && appFilter != "all")
                {
                    query = query.Where(r => string.Equals(r.AppKey, appFilter, StringComparison.OrdinalIgnoreCase));
                }
                if (mediaOnly)
                {
                    query = query.Where(r => r.MediaKind == "image" || r.MediaKind == "file");
                }
                if (!string.IsNullOrWhiteSpace(searchQuery))
                {
                    string q = searchQuery.Trim().ToLowerInvariant();
                    query = query.Where(r =>
                        (r.ChatTitle != null && r.ChatTitle.ToLowerInvariant().Contains(q)) ||
                        (r.Sender != null && r.Sender.ToLowerInvariant().Contains(q)) ||
                        (r.Content != null && r.Content.ToLowerInvariant().Contains(q)) ||
                        (r.MediaName != null && r.MediaName.ToLowerInvariant().Contains(q)));
                }
                return query.OrderByDescending(r => r.RecalledAtMs).ToList();
            }
        }

        public void StageTextMessage(string appKey, string chatTitle, string sender, string content)
        {
            if (string.IsNullOrWhiteSpace(content)) return;
            if (RecallDetector.IsRecallNotice(content)) return;

            lock (_sync)
            {
                long now = RecallDetector.NowMs();
                // Avoid duplicate consecutive identical staged text in same chat within 15s
                for (int i = _stagedMessages.Count - 1; i >= 0; i--)
                {
                    StagedMessage m = _stagedMessages[i];
                    if (now - m.CapturedAtMs > 15000) break;
                    if (m.AppKey == appKey && m.ChatTitle == chatTitle && m.Content == content && m.MediaKind == "none")
                    {
                        return;
                    }
                }

                StagedMessage msg = new StagedMessage
                {
                    AppKey = appKey,
                    AppName = RecallDetector.AppKeyToName(appKey),
                    ChatTitle = chatTitle ?? "",
                    Sender = sender ?? "",
                    Content = content.Trim(),
                    MediaKind = "none",
                    CapturedAtMs = now
                };
                _stagedMessages.Add(msg);
                if (_stagedMessages.Count > 500)
                {
                    _stagedMessages.RemoveRange(0, _stagedMessages.Count - 500);
                }
            }
        }

        public StagedMessage StageMediaCandidate(string appKey, string mediaKind, string originalName, byte[] dataBytes, string sourceFilePath)
        {
            lock (_sync)
            {
                long now = RecallDetector.NowMs();
                string safeName = SanitizeFileName(string.IsNullOrWhiteSpace(originalName) ? "media.bin" : originalName);
                string stagedName = string.Format("{0}_{1}_{2}_{3}", now, appKey, Guid.NewGuid().ToString("N").Substring(0, 8), safeName);
                string destPath = Path.Combine(_stagingDir, stagedName);

                long fileSize = 0;
                try
                {
                    if (dataBytes != null && dataBytes.Length > 0)
                    {
                        File.WriteAllBytes(destPath, dataBytes);
                        fileSize = dataBytes.Length;
                    }
                    else if (!string.IsNullOrEmpty(sourceFilePath) && File.Exists(sourceFilePath))
                    {
                        FileInfo fi = new FileInfo(sourceFilePath);
                        if (fi.Length == 0 || fi.Length > 25L * 1024L * 1024L)
                        {
                            return null; // skip empty or >25MB files for staging
                        }
                        File.Copy(sourceFilePath, destPath, true);
                        fileSize = fi.Length;
                    }
                    else
                    {
                        return null;
                    }
                }
                catch
                {
                    return null;
                }

                StagedMessage staged = new StagedMessage
                {
                    AppKey = appKey,
                    AppName = RecallDetector.AppKeyToName(appKey),
                    ChatTitle = "",
                    Sender = "",
                    Content = mediaKind == "image" ? "[图片]" : ("[文件] " + safeName),
                    MediaKind = mediaKind,
                    StagedFilePath = destPath,
                    MediaName = safeName,
                    MediaSize = fileSize,
                    CapturedAtMs = now
                };

                _stagedMessages.Add(staged);
                EnforceStagingQuotaLocked();
                return staged;
            }
        }

        public RecallRecord PromoteRecall(
            string appKey,
            string chatTitle,
            string noticeText,
            string vanishedText,
            string actorHint,
            string sourceTag)
        {
            RecallRecord created = null;
            lock (_sync)
            {
                long now = RecallDetector.NowMs();
                PurgeExpiredStagingLocked(now);

                // Deduplicate identical recall within 5 seconds
                for (int i = _recalledRecords.Count - 1; i >= 0; i--)
                {
                    RecallRecord r = _recalledRecords[i];
                    if (now - r.RecalledAtMs <= 5000 &&
                        r.AppKey == appKey &&
                        r.ChatTitle == (chatTitle ?? "") &&
                        r.NoticeText == (noticeText ?? "") &&
                        r.Content == (vanishedText ?? r.Content))
                    {
                        return r;
                    }
                }

                string sender = !string.IsNullOrWhiteSpace(actorHint)
                    ? actorHint.Trim()
                    : RecallDetector.ExtractRecallActor(noticeText);
                if (string.IsNullOrWhiteSpace(sender))
                {
                    sender = string.IsNullOrWhiteSpace(chatTitle) ? "对方" : chatTitle;
                }

                string content = (vanishedText ?? "").Trim();
                string mediaKind = "none";
                string mediaPath = "";
                string mediaName = "";
                long mediaSize = 0;

                // If no vanishedText was directly diffed, try the most recent staged text message for this app/chat
                if (string.IsNullOrWhiteSpace(content))
                {
                    StagedMessage recentText = FindBestStagedMessageLocked(appKey, chatTitle, "none", "", now);
                    if (recentText != null)
                    {
                        content = recentText.Content;
                        _stagedMessages.Remove(recentText);
                    }
                }

                // Check if content looks like an image or file placeholder, or if a recent media file was staged
                string extractedFile = RecallDetector.ExtractFilename(content);
                bool wantsFile = !string.IsNullOrEmpty(extractedFile) || RecallDetector.IsFilePlaceholder(content);
                bool wantsImage = RecallDetector.IsImagePlaceholder(content);

                StagedMessage donor = null;
                if (wantsFile)
                {
                    donor = FindBestStagedMessageLocked(appKey, chatTitle, "file", extractedFile, now);
                }
                else if (wantsImage)
                {
                    donor = FindBestStagedMessageLocked(appKey, chatTitle, "image", "", now);
                }
                else if (string.IsNullOrWhiteSpace(content))
                {
                    // Neither text diff nor placeholder: check if any recent image/file was staged in last 180s
                    donor = FindBestStagedMessageLocked(appKey, chatTitle, "any_media", "", now);
                }

                if (donor != null && !string.IsNullOrEmpty(donor.StagedFilePath) && File.Exists(donor.StagedFilePath))
                {
                    string promoted = PromoteStagedFileToVaultLocked(donor.StagedFilePath, donor.MediaName);
                    if (!string.IsNullOrEmpty(promoted))
                    {
                        mediaKind = donor.MediaKind;
                        mediaPath = promoted;
                        mediaName = donor.MediaName;
                        mediaSize = donor.MediaSize;
                        if (string.IsNullOrWhiteSpace(content))
                        {
                            content = donor.Content;
                        }
                        _stagedMessages.Remove(donor);
                    }
                }

                if (string.IsNullOrWhiteSpace(content))
                {
                    content = "[已捕获撤回事件，但原消息未在缓存窗口内或为受保护媒体]";
                }

                created = new RecallRecord
                {
                    AppKey = appKey,
                    AppName = RecallDetector.AppKeyToName(appKey),
                    ChatTitle = string.IsNullOrWhiteSpace(chatTitle) ? sender : chatTitle.Trim(),
                    Sender = sender,
                    Content = content,
                    NoticeText = noticeText ?? "",
                    MediaKind = mediaKind,
                    MediaPath = mediaPath,
                    MediaName = mediaName,
                    MediaSize = mediaSize,
                    SourceTag = string.IsNullOrWhiteSpace(sourceTag) ? "ui_diff" : sourceTag,
                    CapturedAtMs = now,
                    RecalledAtMs = now
                };

                _recalledRecords.Add(created);
                SaveRecordsLocked();
            }

            Action<RecallRecord> handler = OnRecallCaptured;
            if (handler != null && created != null)
            {
                try { handler(created); } catch { }
            }
            return created;
        }

        public bool AttachDelayedMediaToRecord(string recordId, string mediaKind, string originalName, string sourceFilePath)
        {
            if (string.IsNullOrEmpty(recordId) || string.IsNullOrEmpty(sourceFilePath) || !File.Exists(sourceFilePath))
                return false;

            lock (_sync)
            {
                RecallRecord target = _recalledRecords.FirstOrDefault(r => r.Id == recordId);
                if (target == null || !string.IsNullOrEmpty(target.MediaPath)) return false;

                string safeName = SanitizeFileName(string.IsNullOrWhiteSpace(originalName) ? Path.GetFileName(sourceFilePath) : originalName);
                string destName = string.Format("{0}_{1}_{2}", RecallDetector.NowMs(), Guid.NewGuid().ToString("N").Substring(0, 8), safeName);
                string destPath = Path.Combine(_recalledDir, destName);
                try
                {
                    FileInfo fi = new FileInfo(sourceFilePath);
                    if (fi.Length == 0) return false;
                    File.Copy(sourceFilePath, destPath, true);
                    target.MediaKind = mediaKind;
                    target.MediaPath = destPath;
                    target.MediaName = safeName;
                    target.MediaSize = fi.Length;
                    SaveRecordsLocked();
                    return true;
                }
                catch
                {
                    return false;
                }
            }
        }

        private StagedMessage FindBestStagedMessageLocked(string appKey, string chatTitle, string mediaFilter, string filenameHint, long nowMs)
        {
            long windowMs = Math.Max(60, _config.StagingTtlSeconds) * 1000L;
            StagedMessage best = null;

            for (int i = _stagedMessages.Count - 1; i >= 0; i--)
            {
                StagedMessage m = _stagedMessages[i];
                if (nowMs - m.CapturedAtMs > windowMs) continue;

                bool appMatch = string.Equals(m.AppKey, appKey, StringComparison.OrdinalIgnoreCase) ||
                                string.Equals(m.AppKey, "shared", StringComparison.OrdinalIgnoreCase);
                if (!appMatch) continue;

                if (mediaFilter == "none" && m.MediaKind != "none") continue;
                if (mediaFilter == "image" && m.MediaKind != "image") continue;
                if (mediaFilter == "file" && m.MediaKind != "file") continue;
                if (mediaFilter == "any_media" && m.MediaKind == "none") continue;

                if (!string.IsNullOrEmpty(filenameHint) && !string.IsNullOrEmpty(m.MediaName))
                {
                    if (string.Equals(m.MediaName, filenameHint, StringComparison.OrdinalIgnoreCase) ||
                        m.MediaName.IndexOf(filenameHint, StringComparison.OrdinalIgnoreCase) >= 0)
                    {
                        return m; // exact filename match wins immediately
                    }
                }

                if (mediaFilter == "none" && !string.IsNullOrEmpty(chatTitle) && !string.IsNullOrEmpty(m.ChatTitle))
                {
                    if (string.Equals(m.ChatTitle, chatTitle, StringComparison.OrdinalIgnoreCase))
                    {
                        return m;
                    }
                }

                if (best == null)
                {
                    best = m;
                }
            }
            return best;
        }

        private string PromoteStagedFileToVaultLocked(string stagedPath, string originalName)
        {
            try
            {
                string safeName = SanitizeFileName(string.IsNullOrWhiteSpace(originalName) ? Path.GetFileName(stagedPath) : originalName);
                string vaultName = string.Format("{0}_{1}_{2}", RecallDetector.NowMs(), Guid.NewGuid().ToString("N").Substring(0, 8), safeName);
                string vaultPath = Path.Combine(_recalledDir, vaultName);
                File.Copy(stagedPath, vaultPath, true);
                try { File.Delete(stagedPath); } catch { }
                return vaultPath;
            }
            catch
            {
                return "";
            }
        }

        public bool DeleteRecord(string recordId)
        {
            lock (_sync)
            {
                int idx = _recalledRecords.FindIndex(r => r.Id == recordId);
                if (idx < 0) return false;

                RecallRecord rec = _recalledRecords[idx];
                if (!string.IsNullOrEmpty(rec.MediaPath) && File.Exists(rec.MediaPath))
                {
                    try { File.Delete(rec.MediaPath); } catch { }
                }
                _recalledRecords.RemoveAt(idx);
                SaveRecordsLocked();
                return true;
            }
        }

        public void ClearAllRecords()
        {
            lock (_sync)
            {
                for (int i = 0; i < _recalledRecords.Count; i++)
                {
                    string mp = _recalledRecords[i].MediaPath;
                    if (!string.IsNullOrEmpty(mp) && File.Exists(mp))
                    {
                        try { File.Delete(mp); } catch { }
                    }
                }
                _recalledRecords.Clear();
                SaveRecordsLocked();
            }
        }

        public int PurgeExpiredStaging()
        {
            lock (_sync)
            {
                return PurgeExpiredStagingLocked(RecallDetector.NowMs());
            }
        }

        public int ClearAllStagingNow()
        {
            lock (_sync)
            {
                int deleted = 0;
                _stagedMessages.Clear();
                try
                {
                    string[] files = Directory.GetFiles(_stagingDir);
                    for (int i = 0; i < files.Length; i++)
                    {
                        try { File.Delete(files[i]); deleted++; } catch { }
                    }
                }
                catch { }
                return deleted;
            }
        }

        private int PurgeExpiredStagingLocked(long nowMs)
        {
            int deleted = 0;
            long ttlMs = Math.Max(30, _config.StagingTtlSeconds) * 1000L;

            for (int i = _stagedMessages.Count - 1; i >= 0; i--)
            {
                StagedMessage m = _stagedMessages[i];
                if (nowMs - m.CapturedAtMs > ttlMs)
                {
                    if (!string.IsNullOrEmpty(m.StagedFilePath) && File.Exists(m.StagedFilePath))
                    {
                        try { File.Delete(m.StagedFilePath); deleted++; } catch { }
                    }
                    _stagedMessages.RemoveAt(i);
                }
            }

            // Also sweep any orphaned files on disk in staging dir older than TTL
            try
            {
                DateTime cutoff = DateTime.UtcNow.AddSeconds(-Math.Max(30, _config.StagingTtlSeconds));
                string[] files = Directory.GetFiles(_stagingDir);
                for (int i = 0; i < files.Length; i++)
                {
                    try
                    {
                        FileInfo fi = new FileInfo(files[i]);
                        if (fi.LastWriteTimeUtc < cutoff)
                        {
                            fi.Delete();
                            deleted++;
                        }
                    }
                    catch { }
                }
            }
            catch { }

            EnforceStagingQuotaLocked();
            return deleted;
        }

        private void EnforceStagingQuotaLocked()
        {
            long maxBytes = Math.Max(5, _config.StagingMaxMb) * 1024L * 1024L;
            try
            {
                DirectoryInfo di = new DirectoryInfo(_stagingDir);
                FileInfo[] files = di.GetFiles().OrderBy(f => f.LastWriteTimeUtc).ToArray();
                long total = 0;
                for (int i = 0; i < files.Length; i++) total += files[i].Length;

                int idx = 0;
                while (total > maxBytes && idx < files.Length)
                {
                    try
                    {
                        long len = files[idx].Length;
                        files[idx].Delete();
                        total -= len;
                    }
                    catch { }
                    idx++;
                }
            }
            catch { }
        }

        public StagingStats GetStats()
        {
            lock (_sync)
            {
                int fileCount = 0;
                long bytes = 0;
                try
                {
                    DirectoryInfo di = new DirectoryInfo(_stagingDir);
                    FileInfo[] files = di.GetFiles();
                    fileCount = files.Length;
                    for (int i = 0; i < files.Length; i++) bytes += files[i].Length;
                }
                catch { }

                return new StagingStats
                {
                    StagedMessageCount = _stagedMessages.Count,
                    StagedFileCount = fileCount,
                    StagedBytes = bytes,
                    RecalledCount = _recalledRecords.Count
                };
            }
        }

        public static string SanitizeFileName(string name)
        {
            if (string.IsNullOrWhiteSpace(name)) return "file.bin";
            char[] invalid = Path.GetInvalidFileNameChars();
            StringBuilder sb = new StringBuilder(name.Length);
            for (int i = 0; i < name.Length; i++)
            {
                char c = name[i];
                bool bad = false;
                for (int j = 0; j < invalid.Length; j++)
                {
                    if (c == invalid[j]) { bad = true; break; }
                }
                sb.Append(bad ? '_' : c);
            }
            string res = sb.ToString().Trim();
            return string.IsNullOrEmpty(res) ? "file.bin" : res;
        }
    }
}
