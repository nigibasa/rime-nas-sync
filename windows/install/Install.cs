// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Windows.Forms;
using Microsoft.Win32;

namespace RimeNasInstaller
{
    internal static class Package
    {
        internal const string FileName = "rime-nas-schema-windows.zip";

        internal static string Prepare(string directory, string zip)
        {
            string destination = Path.Combine(directory, "WanxiangLite-" + Guid.NewGuid().ToString("N").Substring(0, 12));
            using (var input = File.OpenRead(zip))
            using (var hash = SHA256.Create())
            using (var digest = Assembly.GetExecutingAssembly().GetManifestResourceStream("schema.sha256"))
            {
                foreach (byte value in hash.ComputeHash(input))
                    if (digest.ReadByte() != value) throw new InvalidDataException();
                if (digest.ReadByte() != -1 || Directory.Exists(destination)) throw new InvalidDataException();
                input.Position = 0;
                Directory.CreateDirectory(destination);
                using (var archive = new ZipArchive(input, ZipArchiveMode.Read))
                {
                    foreach (var entry in archive.Entries)
                    {
                        if (entry.FullName.IndexOf(':') >= 0 || Path.IsPathRooted(entry.FullName))
                            throw new InvalidDataException();
                        string file = Path.GetFullPath(Path.Combine(destination, entry.FullName));
                        if (!file.StartsWith(destination + "\\", StringComparison.OrdinalIgnoreCase))
                            throw new InvalidDataException();
                        if (String.IsNullOrEmpty(entry.Name)) continue;
                        Directory.CreateDirectory(Path.GetDirectoryName(file));
                        using (var output = new FileStream(file, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                        using (var source = entry.Open()) source.CopyTo(output);
                    }
                }
            }
            if (!File.Exists(Path.Combine(destination, "wanxiang_lite.schema.yaml"))
                || !File.Exists(Path.Combine(destination, "default.custom.yaml"))
                || File.Exists(Path.Combine(destination, "installation.yaml"))
                || Directory.Exists(Path.Combine(destination, "sync"))) throw new InvalidDataException();
            return destination;
        }
    }

    internal class Weasel
    {
        const string UserKey = @"Software\Rime\Weasel";
        internal static string Find()
        {
            foreach (var view in new[] { RegistryView.Registry32, RegistryView.Registry64 })
            {
                using (var local = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, view))
                using (var key = local.OpenSubKey(UserKey))
                {
                    if (key == null) continue;
                    string root = key.GetValue("WeaselRoot") as string;
                    if (root != null && Path.IsPathRooted(root) && File.Exists(Path.Combine(root, "WeaselServer.exe"))
                        && File.Exists(Path.Combine(root, "WeaselDeployer.exe"))) return root;
                }
            }
            return null;
        }

        internal virtual string Current()
        {
            using (var key = Registry.CurrentUser.OpenSubKey(UserKey))
            {
                if (key == null || key.GetValue("RimeUserDir") == null) return null;
                if (key.GetValueKind("RimeUserDir") != RegistryValueKind.String) throw new InvalidDataException();
                return (string)key.GetValue("RimeUserDir");
            }
        }

        internal virtual void Select(string path)
        {
            using (var key = Registry.CurrentUser.CreateSubKey(UserKey))
            {
                if (path == null) key.DeleteValue("RimeUserDir", false);
                else key.SetValue("RimeUserDir", path, RegistryValueKind.String);
            }
        }

        static void Launch(string exe, string args, bool wait)
        {
            using (Process child = Process.Start(new ProcessStartInfo(exe, args) {
                UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(exe)
            }))
            {
                if (wait && (!child.WaitForExit(240000) || child.ExitCode != 0)) throw new IOException();
            }
        }

        internal virtual void Restart(bool deploy)
        {
            string root = Find();
            if (root == null) throw new FileNotFoundException();
            if (deploy) Launch(Path.Combine(root, "WeaselDeployer.exe"), "/deploy", true);
            // The official server's no-argument entry point restarts the current user's running instance.
            Launch(Path.Combine(root, "WeaselServer.exe"), "", false);
        }
    }

    internal class Switcher
    {
        readonly Weasel client;
        readonly string backup;
        internal Switcher(Weasel weasel, string directory)
        {
            client = weasel;
            backup = Path.Combine(directory, "selection.bin");
        }
        internal bool HasBackup { get { return File.Exists(backup); } }

        internal void Apply(string original, string destination)
        {
            if (HasBackup || client.Current() != original) throw new InvalidOperationException();
            byte[] raw;
            using (var mem = new MemoryStream())
            using (var writer = new BinaryWriter(mem, Encoding.UTF8))
            {
                writer.Write(destination);
                writer.Write(original != null);
                if (original != null) writer.Write(original);
                writer.Flush();
                raw = ProtectedData.Protect(mem.ToArray(), null, DataProtectionScope.CurrentUser);
            }
            string temp = backup + Guid.NewGuid().ToString("N");
            File.WriteAllBytes(temp, raw);
            File.Move(temp, backup);
            try
            {
                client.Select(destination);
                client.Restart(true);
                if (!File.Exists(Path.Combine(destination, "build", "wanxiang_lite.schema.yaml")))
                    throw new InvalidDataException();
            }
            catch
            {
                if (client.Current() == destination) Restore();
                else if (client.Current() == original) File.Delete(backup);
                throw;
            }
        }

        internal void Restore()
        {
            string destination, original;
            byte[] raw = ProtectedData.Unprotect(File.ReadAllBytes(backup), null, DataProtectionScope.CurrentUser);
            using (var reader = new BinaryReader(new MemoryStream(raw), Encoding.UTF8))
            {
                destination = reader.ReadString();
                original = reader.ReadBoolean() ? reader.ReadString() : null;
            }
            if (client.Current() != destination) throw new InvalidOperationException();
            if (!String.IsNullOrEmpty(original) && !Directory.Exists(original)) throw new DirectoryNotFoundException();
            client.Select(original);
            File.Delete(backup);
            client.Restart(false);
        }
    }

    internal static class Setup
    {
        const string Title = "万象 Lite · 小狼毫配置向导";
        [STAThread]
        static int Main()
        {
            Application.EnableVisualStyles();
            try
            {
                if (Weasel.Find() == null)
                {
                    if (MessageBox.Show("未检测到小狼毫。要打开官方 0.17.4 下载页吗？安装后请再次运行本向导。", Title,
                        MessageBoxButtons.YesNo, MessageBoxIcon.Question) == DialogResult.Yes)
                        Process.Start("https://github.com/rime/weasel/releases/tag/0.17.4");
                    return 0;
                }
                var client = new Weasel();
                string directory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "RimeNasProfiles");
                var selection = new Switcher(client, directory);
                if (selection.HasBackup)
                {
                    if (MessageBox.Show("已保留上次切换前的小狼毫目录设置。是否恢复原目录？\n\n请先解除配对并等待同步结束。新旧词库都会保留。只想配对或同步请取消，并打开 RimeNasSync.exe。",
                        Title, MessageBoxButtons.OKCancel, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) == DialogResult.OK)
                    {
                        selection.Restore();
                        MessageBox.Show("已恢复原来的小狼毫目录。万象 Lite 目录仍保留。", Title);
                    }
                    return 0;
                }

                string current = client.Current();
                string active = String.IsNullOrEmpty(current)
                    ? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Rime") : current;
                if (MessageBox.Show("检测到小狼毫。当前用户目录为\n" + active +
                    "\n\n已在使用万象 Lite？可取消并直接打开 RimeNasSync.exe。\n\n继续将校验方案并解压到独立的新目录。" +
                    "原目录原地保留，词库不会自动迁移。请先备份重要数据，暂停旧同步任务。\n\n现在准备独立目录吗？",
                    Title, MessageBoxButtons.OKCancel, MessageBoxIcon.Information, MessageBoxDefaultButton.Button2) != DialogResult.OK)
                    return 0;
                string zip = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, Package.FileName);
                string prepared = Package.Prepare(directory, zip);
                if (MessageBox.Show("方案已准备好。切换当前 Windows 用户的小狼毫目录到\n" + prepared +
                    "\n\n切换时将保存旧目录设置、重新部署并重启小狼毫。请先完成正在进行的输入，部署可能需要几分钟。" +
                    "\n\n点“确定”切换；点“取消”仅保留新文件，不改设置。再次运行向导可恢复旧目录。", Title,
                    MessageBoxButtons.OKCancel, MessageBoxIcon.Question, MessageBoxDefaultButton.Button2) != DialogResult.OK)
                    return 0;
                selection.Apply(current, prepared);
                MessageBox.Show("已部署万象 Lite。请切换到小狼毫，选择几个词，然后运行 RimeNasSync.exe 导入电脑配对。", Title);
                return 0;
            }
            catch (InvalidDataException)
            {
                MessageBox.Show("方案校验或部署失败。请使用同一发行包内的向导与方案，检查小狼毫的当前目录。旧目录未删除。", Title);
            }
            catch (InvalidOperationException)
            {
                MessageBox.Show("当前配置与记录不一致。已停止自动切换，请在小狼毫设置中检查目录。", Title);
            }
            catch
            {
                MessageBox.Show("未能完成操作。请确认已完整解压，原目录可访问，小狼毫可正常启动。请检查当前目录，必要时手工恢复。", Title);
            }
            return 1;
        }
    }
}
