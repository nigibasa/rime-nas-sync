// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Drawing;
using System.IO;
using System.Net;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace RimeNasSync
{
    internal static class Scheduler
    {
        const string Name = "RimeNasSync_WanxiangLite";
        static dynamic Root()
        {
            dynamic service = Activator.CreateInstance(Type.GetTypeFromProgID("Schedule.Service", true));
            service.Connect();
            return service;
        }
        static string Id { get { return System.Security.Principal.WindowsIdentity.GetCurrent().User.Value; } }
        static string TaskName { get { return Name + "_" + Id; } }
        static string Target { get { return Path.Combine(Store.Dir, "RimeNasSync.exe"); } }

        static dynamic TaskRecord()
        {
            dynamic folder = Root().GetFolder(@"\");
            try
            {
                dynamic item = folder.GetTask(TaskName);
                if ((string)item.Definition.Data != Name)
                    throw new InvalidOperationException();
                return item;
            }
            catch (Exception e)
            {
                if (e is FileNotFoundException || (uint)e.HResult == 0x80070002) return null;
                throw;
            }
        }

        internal static bool Enabled()
        {
            dynamic item = TaskRecord();
            return item != null && item.Enabled;
        }

        internal static void Enable()
        {
            bool exists = TaskRecord() != null;
            if (!String.Equals(Application.ExecutablePath, Target, StringComparison.OrdinalIgnoreCase))
                Files.Atomic(Target, File.ReadAllBytes(Application.ExecutablePath));
            dynamic service = Root(), definition = service.NewTask(0);
            definition.Data = Name;
            definition.RegistrationInfo.Description = "小狼毫 · 与配对的 NAS 交换万象 Lite 词库快照";
            definition.Principal.UserId = Id;
            definition.Principal.LogonType = 3; // Interactive user, no stored password
            definition.Principal.RunLevel = 0;
            definition.Settings.DisallowStartIfOnBatteries = false;
            definition.Settings.StopIfGoingOnBatteries = false;
            definition.Settings.StartWhenAvailable = true;
            definition.Settings.ExecutionTimeLimit = "PT5M";
            definition.Settings.MultipleInstances = 2;
            definition.Settings.AllowDemandStart = true;
            dynamic login = definition.Triggers.Create(9);
            login.UserId = Id;
            login.Delay = "PT30S";
            dynamic timer = definition.Triggers.Create(1);
            timer.StartBoundary = DateTime.Now.AddMinutes(30).ToString("yyyy-MM-dd'T'HH:mm:ss", System.Globalization.CultureInfo.InvariantCulture);
            timer.Repetition.Interval = "PT30M";
            dynamic action = definition.Actions.Create(0);
            action.Path = Target;
            action.Arguments = "--sync";
            action.WorkingDirectory = Store.Dir;
            service.GetFolder(@"\").RegisterTaskDefinition(TaskName, definition, exists ? 6 : 2, Id, null, 3);
        }

        internal static void Disable()
        {
            if (TaskRecord() != null) Root().GetFolder(@"\").DeleteTask(TaskName, 0);
        }
    }

    internal static class Store
    {
        internal static readonly string Dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "RimeNasSync");
        internal static readonly string Profile = Path.Combine(Dir, "pairing.bin");
        static readonly string Last = Path.Combine(Dir, "last.txt");
        static readonly string Error = Path.Combine(Dir, "alert.txt");

        internal static string Status()
        {
            try { if (File.Exists(Last)) return File.ReadAllText(Last); } catch {}
            return "尚未同步";
        }
        internal static void Import(byte[] raw)
        {
            Pair.Parse(raw);
            Files.Atomic(Profile, ProtectedData.Protect(raw, null, DataProtectionScope.CurrentUser));
            File.Delete(Error);
            File.Delete(Last);
        }
        internal static void Forget()
        {
            Scheduler.Disable();
            File.Delete(Profile);
            File.Delete(Error);
            File.Delete(Last);
        }

        internal static int Run(bool background)
        {
            using (var mutex = new Mutex(false, @"Local\RimeNasSync_Merge"))
            {
                try { if (!mutex.WaitOne(0)) return 2; }
                catch (AbandonedMutexException) {}
                try { return Execute(background); }
                finally { mutex.ReleaseMutex(); }
            }
        }
        static int Execute(bool background)
        {
            string text;
            bool failed = true;
            bool away = false;
            try
            {
                var raw = ProtectedData.Unprotect(Files.Read(Profile, 131072), null, DataProtectionScope.CurrentUser);
                Pair pair = Pair.Parse(raw);
                if (!pair.OnLan())
                {
                    away = true;
                    text = "正在等待连接 NAS 所在局域网";
                }
                else
                {
                    bool received = Snapshot.Sync(pair, Snapshot.UserDirectory(), Snapshot.Deployer());
                    text = received ? "已接收手机词库并上传电脑快照" : "已上传电脑快照，等待手机首次上传";
                }
                failed = false;
            }
            catch (NoScheme) { text = "没有万象 Lite 快照，请先启用方案并输入几个词"; }
            catch (MergeError) { text = "小狼毫合并未完成，请确认已安装并启用小狼毫"; }
            catch (WebException) { text = "NAS 连接或传输失败，请检查服务、证书和配对"; }
            catch (FileNotFoundException) { text = "找不到配对文件或词库配置，请检查小狼毫与配对"; }
            catch { text = "配对、文件或词库格式异常，请核对配置"; }
            Files.Atomic(Last, Encoding.UTF8.GetBytes(DateTime.Now.ToString("MM-dd HH:mm") + "   " + text));
            if (!failed && !away) File.Delete(Error);
            if (background && failed && !File.Exists(Error))
            {
                using (var icon = new NotifyIcon())
                {
                    icon.Icon = SystemIcons.Warning;
                    icon.Text = "词库同步";
                    icon.Visible = true;
                    icon.ShowBalloonTip(7000, "词库同步失败", text, ToolTipIcon.Warning);
                    Files.Atomic(Error, new byte[] {1});
                    for (int i = 0; i < 70; i++)
                    {
                        Application.DoEvents();
                        Thread.Sleep(100);
                    }
                }
            }
            return failed ? 1 : 0;
        }
    }

    internal sealed class Settings : Form
    {
        Label status, schedule, pair;
        Button once, enable, disable, forget, import;

        internal Settings()
        {
            Text = "词库同步 · 小狼毫";
            Icon = SystemIcons.Application;
            Font = new Font("Microsoft YaHei UI", 10f);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(540, 400);
            BackColor = Color.White;
            ForeColor = Color.FromArgb(31, 43, 59);
            StartPosition = FormStartPosition.CenterScreen;
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            var title = Line("小狼毫 · 词库同步", 17, 42);
            title.Font = new Font(Font.FontFamily, 17f, FontStyle.Bold);
            Line("万象 Lite  /  家庭局域网", 60, 30).ForeColor = Color.SteelBlue;
            pair = Line("", 97, 28);
            schedule = Line("", 125, 28);
            status = Line("", 156, 50);
            import = ActionButton("导入电脑配对文件", 24, 213, 230, Import);
            once = ActionButton("立即同步", 267, 213, 248, Sync);
            enable = ActionButton("开启自动同步", 24, 266, 156, delegate { Scheduler.Enable(); RefreshState(); Sync(); });
            disable = ActionButton("移除定时任务", 192, 266, 156, delegate { Scheduler.Disable(); });
            forget = ActionButton("解除配对", 359, 266, 156, delegate {
                if (MessageBox.Show("停止自动同步并清除本机配对？已保存的词库和 NAS 数据会保留。", Text,
                    MessageBoxButtons.OKCancel) == DialogResult.OK) Store.Forget();
            });
            Line("启用后登录时及每 30 分钟检查一次。只交换万象 Lite 用户词库快照。请妥善保管配对文件。", 331, 60).ForeColor = Color.DimGray;
            RefreshState();
        }

        Label Line(string value, int top, int height)
        {
            var line = new Label { Left = 24, Top = top, Width = 492, Height = height, Text = value };
            Controls.Add(line);
            return line;
        }
        Button ActionButton(string label, int x, int y, int width, Action action)
        {
            var button = new Button { Left = x, Width = width, Top = y, Height = 42, Text = label, UseVisualStyleBackColor = true };
            button.Click += delegate {
                try { action(); }
                catch { MessageBox.Show("操作未完成，请检查文件和权限。任务计划程序需要允许当前用户管理自己的任务。", Text); }
                if (Enabled) RefreshState();
            };
            Controls.Add(button);
            return button;
        }

        void RefreshState()
        {
            bool paired = File.Exists(Store.Profile);
            pair.Text = paired ? "已保存电脑配对" : "请导入 NAS 生成的 pc.rimepair";
            once.Enabled = paired;
            forget.Enabled = paired;
            try
            {
                bool on = Scheduler.Enabled();
                schedule.Text = on ? "自动同步已开启" : "自动同步已关闭";
                enable.Enabled = paired;
                enable.Text = on ? "更新定时任务" : "开启自动同步";
                disable.Enabled = on;
            }
            catch
            {
                schedule.Text = "无法访问系统任务计划程序，仍可手动同步";
                enable.Enabled = disable.Enabled = false;
            }
            status.Text = Store.Status();
        }

        void Import()
        {
            using (var dialog = new OpenFileDialog())
            {
                dialog.Title = "选择 NAS 生成的电脑配对文件";
                dialog.Filter = "电脑配对文件|*.rimepair|所有文件|*.*";
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                byte[] contents = Files.Read(dialog.FileName, 65536);
                Pair config;
                try { config = Pair.Parse(contents); }
                catch { MessageBox.Show("无法读取电脑配对，请选择有效且未过期的 pc.rimepair。", Text); return; }
                if (MessageBox.Show("将个人词库同步到 " + config.host + ":" + config.port +
                    "？请确认配对文件来自你信任的 NAS。更换配对会保留本地词库。", Text,
                    MessageBoxButtons.OKCancel, MessageBoxIcon.Question) == DialogResult.OK)
                    Store.Import(contents);
            }
        }

        async void Sync()
        {
            Enabled = false;
            status.Text = "正在检查局域网和词库…";
            try
            {
                int code = await Task.Run(() => Store.Run(false));
                RefreshState();
                if (code == 2) status.Text = "已有同步任务在运行";
            }
            catch { status.Text = "无法保存状态，请检查写入权限"; }
            finally { Enabled = true; }
        }
    }

    internal static class Program
    {
        [STAThread]
        static int Main(string[] args)
        {
            bool background = args.Length == 1 && args[0] == "--sync";
            try
            {
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                Directory.CreateDirectory(Store.Dir);
                if (background) return File.Exists(Store.Profile) ? Store.Run(true) : 0;
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Application.Run(new Settings());
                return 0;
            }
            catch
            {
                if (!background) MessageBox.Show("无法启动，请检查本机用户目录的访问权限。", "词库同步");
                return 1;
            }
        }
    }
}
