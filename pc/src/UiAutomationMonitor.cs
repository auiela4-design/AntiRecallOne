using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Text;
using System.Threading;
using System.Windows;
using System.Windows.Automation;

namespace AntiRecallOnePC
{
    public class WindowSnapshot
    {
        public string AppKey { get; set; }
        public string ChatTitle { get; set; }
        public List<string> AllItems { get; set; }
        public List<string> Bubbles { get; set; }
        public Dictionary<string, int> RecallNoticeCounts { get; set; }
        public long UpdatedAtMs { get; set; }

        public WindowSnapshot()
        {
            AllItems = new List<string>();
            Bubbles = new List<string>();
            RecallNoticeCounts = new Dictionary<string, int>(StringComparer.Ordinal);
        }
    }

    public class DetectedRecallEvent
    {
        public string NoticeText { get; set; }
        public string VanishedContent { get; set; }
        public string Actor { get; set; }
    }

    public static class RecallSnapshotDiffer
    {
        public static WindowSnapshot BuildSnapshot(string appKey, string chatTitle, List<string> rawItems)
        {
            WindowSnapshot snap = new WindowSnapshot
            {
                AppKey = appKey ?? "",
                ChatTitle = chatTitle ?? "",
                UpdatedAtMs = RecallDetector.NowMs()
            };

            if (rawItems == null) return snap;

            for (int i = 0; i < rawItems.Count; i++)
            {
                string item = (rawItems[i] ?? "").Trim();
                if (string.IsNullOrEmpty(item)) continue;
                if (RecallDetector.IsUiNoiseOrTimestamp(item)) continue;
                if (appKey == "douyin" && RecallDetector.IsDouyinCommentNoise(item)) continue;

                snap.AllItems.Add(item);
                if (RecallDetector.IsRecallNotice(item))
                {
                    int cnt;
                    snap.RecallNoticeCounts.TryGetValue(item, out cnt);
                    snap.RecallNoticeCounts[item] = cnt + 1;
                }
                else
                {
                    snap.Bubbles.Add(item);
                }
            }
            return snap;
        }

        public static List<DetectedRecallEvent> DetectRecalls(WindowSnapshot prev, WindowSnapshot curr, bool captureSelfRecall)
        {
            List<DetectedRecallEvent> events = new List<DetectedRecallEvent>();
            if (prev == null || curr == null) return events;
            if (!string.Equals(prev.AppKey, curr.AppKey, StringComparison.OrdinalIgnoreCase)) return events;
            if (curr.AllItems.Count == 0) return events;

            // Guard 1: Chat title changed => user switched conversations
            if (!string.IsNullOrEmpty(prev.ChatTitle) && !string.IsNullOrEmpty(curr.ChatTitle) &&
                !string.Equals(prev.ChatTitle, curr.ChatTitle, StringComparison.Ordinal))
            {
                return events;
            }

            // Guard 2: Low overlap between snapshots => chat switch or big jump in history
            double overlap = ComputeOverlapRatio(prev.AllItems, curr.AllItems);
            if (prev.AllItems.Count >= 3 && overlap < 0.25)
            {
                return events;
            }

            // Guard 3: Detect scroll-up (old history scrolling into the top while recent bottom items leave)
            bool scrolledUp = IsScrollUpTransition(prev.AllItems, curr.AllItems);

            // Check each recall notice whose occurrence count increased
            foreach (KeyValuePair<string, int> kv in curr.RecallNoticeCounts)
            {
                int prevCount = 0;
                prev.RecallNoticeCounts.TryGetValue(kv.Key, out prevCount);
                if (kv.Value <= prevCount) continue;

                string notice = kv.Key;
                if (RecallDetector.IsSelfRecallNotice(notice) && !captureSelfRecall)
                {
                    continue;
                }

                int noticeIdx = FindNewNoticeIndex(prev.AllItems, curr.AllItems, notice);
                if (noticeIdx < 0) continue;

                // If user scrolled up and the "new" recall notice appeared in the upper half of the list,
                // it is an old historical recall scrolling into view — ignore it!
                if (scrolledUp && noticeIdx < Math.Max(1, curr.AllItems.Count - 2))
                {
                    continue;
                }

                // Even without a full scroll-up, a recall notice suddenly appearing at index 0 of a long list
                // with no adjacent vanished bubble is almost always scroll-in noise.
                string vanished = FindExactReplacedBubble(prev.AllItems, curr.AllItems, noticeIdx);
                if (string.IsNullOrEmpty(vanished) && noticeIdx == 0 && curr.AllItems.Count >= 4)
                {
                    continue;
                }

                events.Add(new DetectedRecallEvent
                {
                    NoticeText = notice,
                    VanishedContent = vanished,
                    Actor = RecallDetector.ExtractRecallActor(notice)
                });
            }

            return events;
        }

        private static double ComputeOverlapRatio(List<string> a, List<string> b)
        {
            if (a.Count == 0 || b.Count == 0) return 0.0;
            Dictionary<string, int> counts = new Dictionary<string, int>(StringComparer.Ordinal);
            for (int i = 0; i < b.Count; i++)
            {
                int c;
                counts.TryGetValue(b[i], out c);
                counts[b[i]] = c + 1;
            }
            int matched = 0;
            for (int i = 0; i < a.Count; i++)
            {
                int c;
                if (counts.TryGetValue(a[i], out c) && c > 0)
                {
                    matched++;
                    counts[a[i]] = c - 1;
                }
            }
            return (double)matched / Math.Min(a.Count, b.Count);
        }

        private static bool IsScrollUpTransition(List<string> prev, List<string> curr)
        {
            if (prev.Count < 3 || curr.Count < 3) return false;
            // If prev[0] moved downwards in curr (index >= 1) AND prev[last] is no longer at curr[last]
            int movedIdx = curr.IndexOf(prev[0]);
            if (movedIdx >= 1)
            {
                string prevLast = prev[prev.Count - 1];
                string currLast = curr[curr.Count - 1];
                if (!string.Equals(prevLast, currLast, StringComparison.Ordinal) &&
                    !RecallDetector.IsRecallNotice(currLast))
                {
                    return true;
                }
            }
            return false;
        }

        private static int FindNewNoticeIndex(List<string> prev, List<string> curr, string notice)
        {
            // Prefer the last (most recent) occurrence of notice in curr whose preceding item didn't already have it in prev
            int lastMatch = -1;
            for (int i = curr.Count - 1; i >= 0; i--)
            {
                if (!string.Equals(curr[i], notice, StringComparison.Ordinal)) continue;
                lastMatch = i;

                // Check if this exact neighbor pair already existed in prev
                string above = i > 0 ? curr[i - 1] : null;
                bool existedAtSameSpot = false;
                for (int p = 0; p < prev.Count; p++)
                {
                    if (!string.Equals(prev[p], notice, StringComparison.Ordinal)) continue;
                    string pAbove = p > 0 ? prev[p - 1] : null;
                    if (string.Equals(above, pAbove, StringComparison.Ordinal))
                    {
                        existedAtSameSpot = true;
                        break;
                    }
                }
                if (!existedAtSameSpot) return i;
            }
            return lastMatch;
        }

        private static string FindExactReplacedBubble(List<string> prev, List<string> curr, int noticeIdx)
        {
            if (prev == null || prev.Count == 0) return "";

            // Build multiset of curr normal bubbles
            Dictionary<string, int> currCounts = new Dictionary<string, int>(StringComparer.Ordinal);
            for (int i = 0; i < curr.Count; i++)
            {
                if (RecallDetector.IsRecallNotice(curr[i])) continue;
                int c;
                currCounts.TryGetValue(curr[i], out c);
                currCounts[curr[i]] = c + 1;
            }

            // Collect vanished indices in prev (preserving order)
            List<int> vanishedIndices = new List<int>();
            Dictionary<string, int> tempCurr = new Dictionary<string, int>(currCounts, StringComparer.Ordinal);
            for (int i = 0; i < prev.Count; i++)
            {
                string item = prev[i];
                if (RecallDetector.IsRecallNotice(item)) continue;
                int c;
                if (tempCurr.TryGetValue(item, out c) && c > 0)
                {
                    tempCurr[item] = c - 1;
                }
                else
                {
                    vanishedIndices.Add(i);
                }
            }

            if (vanishedIndices.Count == 0) return "";
            if (vanishedIndices.Count == 1) return prev[vanishedIndices[0]];

            // 1. Anchor alignment: look at the item immediately above noticeIdx in curr
            if (noticeIdx > 0)
            {
                string aboveAnchor = curr[noticeIdx - 1];
                int anchorPos = prev.LastIndexOf(aboveAnchor);
                if (anchorPos >= 0 && anchorPos + 1 < prev.Count)
                {
                    // Check if prev[anchorPos + 1] is one of the vanished bubbles!
                    if (vanishedIndices.Contains(anchorPos + 1))
                    {
                        return prev[anchorPos + 1];
                    }
                }
            }

            // 2. Anchor alignment: look at the item immediately below noticeIdx in curr
            if (noticeIdx + 1 < curr.Count)
            {
                string belowAnchor = curr[noticeIdx + 1];
                int anchorPos = prev.IndexOf(belowAnchor);
                if (anchorPos > 0 && vanishedIndices.Contains(anchorPos - 1))
                {
                    return prev[anchorPos - 1];
                }
            }

            // 3. Fallback: pick the vanished bubble closest in index to noticeIdx (never blindly pick top scrolled-off item 0 if a closer one exists)
            int bestIdx = vanishedIndices[vanishedIndices.Count - 1];
            int bestDist = Math.Abs(bestIdx - noticeIdx);
            for (int i = vanishedIndices.Count - 2; i >= 0; i--)
            {
                int idx = vanishedIndices[i];
                int dist = Math.Abs(idx - noticeIdx);
                if (dist < bestDist)
                {
                    bestDist = dist;
                    bestIdx = idx;
                }
            }
            return prev[bestIdx];
        }
    }

    public class UiAutomationMonitor : IDisposable
    {
        private readonly StorageManager _storage;
        private readonly FileWatcherService _fileWatcher;
        private readonly Dictionary<int, WindowSnapshot> _snapshots = new Dictionary<int, WindowSnapshot>();
        private Thread _workerThread;
        private volatile bool _running;
        private int _purgeCounter;

        private static readonly string[] IgnoredListNames = new string[]
        {
            "会话", "聊天列表", "联系人", "通讯录", "搜索", "Session", "Conversation", "Contacts", "Navigation"
        };

        private static readonly string[] PreferredMessageListNames = new string[]
        {
            "消息", "聊天消息", "Message", "Messages", "Chat"
        };

        public event Action<string> OnStatusChanged;
        public string LastStatus { get; private set; }

        public UiAutomationMonitor(StorageManager storage, FileWatcherService fileWatcher)
        {
            _storage = storage;
            _fileWatcher = fileWatcher;
            LastStatus = "等待启动";
        }

        public void Start()
        {
            if (_running) return;
            _running = true;
            _workerThread = new Thread(MonitorLoop);
            _workerThread.IsBackground = true;
            _workerThread.SetApartmentState(ApartmentState.STA);
            _workerThread.Name = "AntiRecallOnePC_UIA";
            _workerThread.Start();
        }

        public void Stop()
        {
            _running = false;
            if (_workerThread != null && _workerThread.IsAlive)
            {
                try { _workerThread.Join(1200); } catch { }
            }
        }

        public void Dispose()
        {
            Stop();
        }

        private void MonitorLoop()
        {
            SetStatus("运行中 · 正在监听 微信 / QQ / 抖音 窗口");

            while (_running)
            {
                try
                {
                    ScanTargetProcesses();

                    _purgeCounter++;
                    if (_purgeCounter >= 20)
                    {
                        _purgeCounter = 0;
                        _storage.PurgeExpiredStaging();
                    }
                }
                catch { }

                for (int i = 0; i < 8 && _running; i++)
                {
                    Thread.Sleep(100);
                }
            }
            SetStatus("已暂停监听");
        }

        private void ScanTargetProcesses()
        {
            AppConfig cfg = _storage.GetConfig();
            HashSet<int> activeHwnds = new HashSet<int>();
            List<string> detectedApps = new List<string>();

            Process[] procs = Process.GetProcesses();
            for (int i = 0; i < procs.Length; i++)
            {
                Process p = procs[i];
                try
                {
                    string pname = (p.ProcessName ?? "").ToLowerInvariant();
                    string appKey = MapProcessToAppKey(pname);
                    if (string.IsNullOrEmpty(appKey)) continue;

                    if (appKey == "wechat" && !cfg.MonitorWeChat) continue;
                    if (appKey == "qq" && !cfg.MonitorQQ) continue;
                    if (appKey == "douyin" && !cfg.MonitorDouyin) continue;

                    IntPtr hwnd = p.MainWindowHandle;
                    if (hwnd == IntPtr.Zero) continue;

                    int hwndInt = hwnd.ToInt32();
                    activeHwnds.Add(hwndInt);

                    string appName = RecallDetector.AppKeyToName(appKey);
                    if (!detectedApps.Contains(appName)) detectedApps.Add(appName);

                    InspectWindow(hwnd, hwndInt, appKey, p.MainWindowTitle ?? "", cfg);
                }
                catch { }
                finally
                {
                    try { p.Dispose(); } catch { }
                }
            }

            List<int> staleKeys = new List<int>();
            foreach (int k in _snapshots.Keys)
            {
                if (!activeHwnds.Contains(k)) staleKeys.Add(k);
            }
            for (int i = 0; i < staleKeys.Count; i++)
            {
                _snapshots.Remove(staleKeys[i]);
            }

            if (detectedApps.Count > 0)
            {
                SetStatus("监听中 · 已连接: " + string.Join(" / ", detectedApps.ToArray()));
            }
            else
            {
                SetStatus("监听中 · 等待打开 微信 / QQ / 抖音 窗口");
            }
        }

        private static string MapProcessToAppKey(string lowerProcName)
        {
            if (lowerProcName == "wechat" || lowerProcName == "weixin") return "wechat";
            if (lowerProcName == "qq" || lowerProcName == "tim") return "qq";
            if (lowerProcName == "douyin") return "douyin";
            return null;
        }

        private void InspectWindow(IntPtr hwnd, int hwndInt, string appKey, string windowTitle, AppConfig cfg)
        {
            AutomationElement root = null;
            try
            {
                root = AutomationElement.FromHandle(hwnd);
            }
            catch
            {
                return;
            }
            if (root == null) return;

            List<string> rawItems = ExtractChatMessageItems(root, appKey);
            if (rawItems.Count == 0) return;

            string chatTitle = ResolveChatTitle(root, windowTitle, appKey);
            WindowSnapshot current = RecallSnapshotDiffer.BuildSnapshot(appKey, chatTitle, rawItems);
            if (current.AllItems.Count == 0) return;

            // Stage only real message bubbles (already filtered for timestamps/UI chrome/recall notices)
            for (int i = 0; i < current.Bubbles.Count; i++)
            {
                _storage.StageTextMessage(appKey, chatTitle, "", current.Bubbles[i]);
            }

            WindowSnapshot prev;
            if (_snapshots.TryGetValue(hwndInt, out prev))
            {
                List<DetectedRecallEvent> detected = RecallSnapshotDiffer.DetectRecalls(prev, current, cfg.CaptureSelfRecall);
                for (int i = 0; i < detected.Count; i++)
                {
                    DetectedRecallEvent ev = detected[i];
                    RecallRecord rec = _storage.PromoteRecall(
                        appKey,
                        chatTitle,
                        ev.NoticeText,
                        ev.VanishedContent,
                        ev.Actor,
                        "ui_diff");

                    if (rec != null && string.IsNullOrEmpty(rec.MediaPath))
                    {
                        string fname = RecallDetector.ExtractFilename(rec.Content);
                        if (!string.IsNullOrEmpty(fname))
                        {
                            ScheduleDelayedFileAttach(rec.Id, appKey, fname);
                        }
                    }
                }
            }

            _snapshots[hwndInt] = current;
        }

        private void ScheduleDelayedFileAttach(string recordId, string appKey, string filename)
        {
            ThreadPool.QueueUserWorkItem(_ =>
            {
                int[] delays = new int[] { 4000, 8000 };
                for (int i = 0; i < delays.Length; i++)
                {
                    Thread.Sleep(delays[i]);
                    if (!_running) return;
                    string found = _fileWatcher.FindRecentFileByName(appKey, filename);
                    if (!string.IsNullOrEmpty(found))
                    {
                        _storage.AttachDelayedMediaToRecord(recordId, "file", filename, found);
                        return;
                    }
                }
            });
        }

        private static List<string> ExtractChatMessageItems(AutomationElement root, string appKey)
        {
            List<string> result = new List<string>();
            try
            {
                Rect winRect = SafeGetRect(root);
                Condition listCond = new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.List);
                AutomationElementCollection lists = root.FindAll(TreeScope.Descendants, listCond);
                if (lists == null || lists.Count == 0) return result;

                AutomationElement bestList = PickBestMessageList(lists, winRect, appKey);
                if (bestList == null) return result;

                Condition itemCond = new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.ListItem);
                AutomationElementCollection items = bestList.FindAll(TreeScope.Children, itemCond);
                if (items == null || items.Count == 0) return result;

                int start = Math.Max(0, items.Count - 35);
                for (int j = start; j < items.Count; j++)
                {
                    string txt = ExtractItemText(items[j]);
                    if (!string.IsNullOrWhiteSpace(txt) && txt.Length <= 800)
                    {
                        result.Add(txt.Trim());
                    }
                }
            }
            catch { }
            return result;
        }

        private static AutomationElement PickBestMessageList(AutomationElementCollection lists, Rect winRect, string appKey)
        {
            AutomationElement best = null;
            double bestScore = -1;

            for (int i = 0; i < lists.Count; i++)
            {
                AutomationElement el = lists[i];
                string name = SafeGetName(el);
                if (IsIgnoredListName(name)) continue;
                if (appKey == "douyin" && RecallDetector.IsDouyinCommentNoise(name)) continue;

                Rect r = SafeGetRect(el);
                if (r.Width < 160 || r.Height < 120) continue;

                double score = r.Width * r.Height;

                // Strongly prefer lists explicitly named "消息" / "Message"
                if (IsPreferredMessageListName(name))
                {
                    score += 5000000;
                }

                // In split-pane chat windows (WeChat / QQ / Douyin), the message pane is on the right side
                if (winRect.Width > 300 && r.Left >= winRect.Left + winRect.Width * 0.18)
                {
                    score += 1000000;
                }

                if (score > bestScore)
                {
                    bestScore = score;
                    best = el;
                }
            }
            return best;
        }

        private static string ExtractItemText(AutomationElement item)
        {
            string direct = SafeGetName(item).Trim();
            if (!string.IsNullOrEmpty(direct) && direct != "消息" && direct != "ListItem")
            {
                return direct;
            }

            // Fallback: inspect child Text elements (important for QQ NT / WeChat 4.0 / Douyin PC)
            try
            {
                Condition textCond = new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Text);
                AutomationElementCollection texts = item.FindAll(TreeScope.Descendants, textCond);
                if (texts != null && texts.Count > 0)
                {
                    StringBuilder sb = new StringBuilder();
                    int limit = Math.Min(texts.Count, 8);
                    for (int i = 0; i < limit; i++)
                    {
                        string t = SafeGetName(texts[i]).Trim();
                        if (string.IsNullOrEmpty(t) || RecallDetector.IsUiNoiseOrTimestamp(t)) continue;
                        if (sb.Length > 0) sb.Append(" ");
                        sb.Append(t);
                    }
                    return sb.ToString().Trim();
                }
            }
            catch { }
            return direct;
        }

        private static bool IsIgnoredListName(string name)
        {
            if (string.IsNullOrWhiteSpace(name)) return false;
            for (int i = 0; i < IgnoredListNames.Length; i++)
            {
                if (name.IndexOf(IgnoredListNames[i], StringComparison.OrdinalIgnoreCase) >= 0) return true;
            }
            return false;
        }

        private static bool IsPreferredMessageListName(string name)
        {
            if (string.IsNullOrWhiteSpace(name)) return false;
            for (int i = 0; i < PreferredMessageListNames.Length; i++)
            {
                if (name.IndexOf(PreferredMessageListNames[i], StringComparison.OrdinalIgnoreCase) >= 0) return true;
            }
            return false;
        }

        private static Rect SafeGetRect(AutomationElement el)
        {
            try
            {
                return el.Current.BoundingRectangle;
            }
            catch
            {
                return Rect.Empty;
            }
        }

        private static string SafeGetName(AutomationElement el)
        {
            try
            {
                return el.Current.Name ?? "";
            }
            catch
            {
                return "";
            }
        }

        private static string ResolveChatTitle(AutomationElement root, string windowTitle, string appKey)
        {
            string baseTitle = string.IsNullOrWhiteSpace(windowTitle)
                ? (RecallDetector.AppKeyToName(appKey) + " 聊天")
                : windowTitle.Trim();

            // If window title is generic ("微信" / "QQ" / "抖音"), try reading the active chat header text
            if (baseTitle == "微信" || baseTitle == "WeChat" || baseTitle == "QQ" || baseTitle == "抖音")
            {
                try
                {
                    Rect winRect = SafeGetRect(root);
                    if (winRect.Width > 300)
                    {
                        Condition txtCond = new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Text);
                        AutomationElementCollection texts = root.FindAll(TreeScope.Descendants, txtCond);
                        if (texts != null)
                        {
                            int limit = Math.Min(texts.Count, 30);
                            for (int i = 0; i < limit; i++)
                            {
                                Rect tr = SafeGetRect(texts[i]);
                                // Top-right chat header area
                                if (tr.Left >= winRect.Left + winRect.Width * 0.22 &&
                                    tr.Top >= winRect.Top &&
                                    tr.Top <= winRect.Top + 90)
                                {
                                    string t = SafeGetName(texts[i]).Trim();
                                    if (!string.IsNullOrEmpty(t) && t.Length <= 40 && !RecallDetector.IsUiNoiseOrTimestamp(t))
                                    {
                                        return t;
                                    }
                                }
                            }
                        }
                    }
                }
                catch { }
            }
            return baseTitle;
        }

        private void SetStatus(string status)
        {
            if (LastStatus == status) return;
            LastStatus = status;
            Action<string> h = OnStatusChanged;
            if (h != null)
            {
                try { h(status); } catch { }
            }
        }
    }
}
