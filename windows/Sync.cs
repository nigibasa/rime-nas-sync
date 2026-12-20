// SPDX-License-Identifier: GPL-3.0-or-later
using System;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;
using Microsoft.Win32;

namespace RimeNasSync
{
    internal sealed class Pair
    {
        public int version { get; set; }
        public string role { get; set; }
        public string host { get; set; }
        public int port { get; set; }
        public string token { get; set; }
        public string certificate { get; set; }
        public string dictionary { get; set; }

        internal static Pair Parse(byte[] bytes)
        {
            if (bytes.Length > 65536) throw new InvalidDataException();
            var json = new JavaScriptSerializer { MaxJsonLength = 65536, RecursionLimit = 6 };
            var cfg = json.Deserialize<Pair>(new UTF8Encoding(false, true).GetString(bytes).TrimStart('\uFEFF'));
            IPAddress ip;
            if (cfg == null || cfg.version != 1 || cfg.role != "pc" || cfg.dictionary != "wanxiang_lite"
                || cfg.port < 1 || cfg.port > 65535 || !IPAddress.TryParse(cfg.host, out ip)
                || cfg.host != ip.ToString() || !PrivateAddress(ip)
                || !Regex.IsMatch(cfg.token ?? "", @"\A[a-f0-9]{64}\z"))
                throw new InvalidDataException();
            byte[] der = Convert.FromBase64String(cfg.certificate);
            if (X509Certificate2.GetCertContentType(der) != X509ContentType.Cert) throw new InvalidDataException();
            var cert = new X509Certificate2(der);
            if (cert.NotAfter <= DateTime.Now || cert.NotBefore > DateTime.Now
                || Convert.ToBase64String(cert.RawData) != cfg.certificate) throw new InvalidDataException();
            return cfg;
        }

        internal static bool PrivateAddress(IPAddress ip)
        {
            var b = ip.GetAddressBytes();
            return b.Length == 4 && (b[0] == 10 || (b[0] == 172 && b[1] >= 16 && b[1] <= 31)
                || (b[0] == 192 && b[1] == 168));
        }

        internal bool OnLan()
        {
            var target = IPAddress.Parse(host).GetAddressBytes();
            foreach (var adapter in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (adapter.OperationalStatus != OperationalStatus.Up) continue;
                if (adapter.NetworkInterfaceType != NetworkInterfaceType.Ethernet
                    && adapter.NetworkInterfaceType != NetworkInterfaceType.Wireless80211
                    && adapter.NetworkInterfaceType != NetworkInterfaceType.GigabitEthernet) continue;
                foreach (var entry in adapter.GetIPProperties().UnicastAddresses)
                {
                    if (entry.Address.AddressFamily != AddressFamily.InterNetwork || entry.IPv4Mask == null) continue;
                    byte[] mask = entry.IPv4Mask.GetAddressBytes(), address = entry.Address.GetAddressBytes();
                    bool same = mask[0] != 0;
                    for (int i = 0; i < 4; i++)
                        if ((target[i] & mask[i]) != (address[i] & mask[i])) same = false;
                    if (same) return true;
                }
            }
            return false;
        }

        internal byte[] Exchange(byte[] outgoing)
        {
            var request = (HttpWebRequest)WebRequest.Create("https://" + host + ":" + port + "/v1/lexicon");
            request.Proxy = null;
            request.AllowAutoRedirect = false;
            request.KeepAlive = false;
            request.Timeout = 12000;
            request.ReadWriteTimeout = 12000;
            request.Method = outgoing == null ? "GET" : "PUT";
            request.Headers[HttpRequestHeader.Authorization] = "Bearer " + token;
            request.ServerCertificateValidationCallback = delegate(object sender, X509Certificate cert,
                    X509Chain chain, SslPolicyErrors errors)
            {
                // Trust only the exact certificate provided out of band. Self-signed chain errors are expected.
                if (cert == null || (errors & ~SslPolicyErrors.RemoteCertificateChainErrors) != 0) return false;
                var leaf = new X509Certificate2(cert);
                return leaf.NotBefore <= DateTime.Now && DateTime.Now < leaf.NotAfter
                    && Convert.ToBase64String(leaf.RawData) == certificate;
            };

            try
            {
                if (outgoing != null)
                {
                    request.ContentType = "application/octet-stream";
                    request.ContentLength = outgoing.Length;
                    using (Stream stream = request.GetRequestStream())
                        stream.Write(outgoing, 0, outgoing.Length);
                }
                using (var response = (HttpWebResponse)request.GetResponse())
                {
                    if (outgoing == null && response.StatusCode == HttpStatusCode.NoContent) return null;
                    if (response.StatusCode != HttpStatusCode.OK) throw new InvalidDataException();
                    using (Stream stream = response.GetResponseStream())
                    {
                        byte[] data = Files.Read(stream, outgoing == null ? Snapshot.Max : 64);
                        if (response.ContentLength >= 0 && response.ContentLength != data.Length)
                            throw new InvalidDataException();
                        if (outgoing != null)
                        {
                            using (SHA256 hash = SHA256.Create())
                            {
                                string digest = BitConverter.ToString(hash.ComputeHash(outgoing)).Replace("-", "").ToLowerInvariant();
                                if (Encoding.ASCII.GetString(data) != digest) throw new InvalidDataException();
                            }
                        }
                        return data;
                    }
                }
            }
            catch (WebException ex)
            {
                if (ex.Response != null) ex.Response.Dispose();
                throw;
            }
        }
    }

    internal static class Files
    {
        internal static byte[] Read(Stream stream, int max)
        {
            using (var content = new MemoryStream())
            {
                byte[] buf = new byte[32768];
                int n;
                while ((n = stream.Read(buf, 0, buf.Length)) > 0)
                {
                    if (content.Length + n > max) throw new InvalidDataException();
                    content.Write(buf, 0, n);
                }
                return content.ToArray();
            }
        }

        internal static byte[] Read(string file, int max)
        {
            using (var input = File.OpenRead(file)) return Read(input, max);
        }

        internal static void Atomic(string file, byte[] bytes)
        {
            string temp = file + "." + Guid.NewGuid().ToString("N") + ".tmp";
            try
            {
                using (var f = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                {
                    f.Write(bytes, 0, bytes.Length);
                    f.Flush(true);
                }
                if (File.Exists(file)) File.Replace(temp, file, null);
                else File.Move(temp, file);
            }
            finally { if (File.Exists(temp)) File.Delete(temp); }
        }

        internal static void CheckLink(string path)
        {
            if ((Directory.Exists(path) || File.Exists(path)) && (File.GetAttributes(path) & FileAttributes.ReparsePoint) != 0)
                throw new InvalidDataException();
        }
    }

    internal sealed class MergeError : Exception {}
    internal sealed class NoScheme : Exception {}

    internal static class Snapshot
    {
        internal const int Max = 16777216;
        internal const string Name = "wanxiang_lite.userdb.txt";

        internal static string UserDirectory()
        {
            string val = Registry.GetValue(@"HKEY_CURRENT_USER\Software\Rime\Weasel", "RimeUserDir", null) as string;
            if (String.IsNullOrWhiteSpace(val))
                return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Rime");
            if (!Path.IsPathRooted(val)) throw new InvalidDataException();
            return Path.GetFullPath(val);
        }

        internal static string Deployer()
        {
            foreach (var view in new[] {RegistryView.Registry32, RegistryView.Registry64})
            {
                using (var local = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, view))
                using (var key = local.OpenSubKey(@"SOFTWARE\Rime\Weasel"))
                {
                    if (key == null) continue;
                    var dir = key.GetValue("WeaselRoot") as string;
                    if (String.IsNullOrEmpty(dir) || !Path.IsPathRooted(dir)) continue;
                    var exe = Path.Combine(dir, "WeaselDeployer.exe");
                    if (File.Exists(exe)) return exe;
                }
            }
            throw new MergeError();
        }

        static string CheckId(string id)
        {
            if (!Regex.IsMatch(id, @"\A[A-Za-z0-9_-]{1,80}\z") ||
                Regex.IsMatch(id, @"\A(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])\z", RegexOptions.IgnoreCase))
                throw new InvalidDataException();
            return id;
        }

        internal static string Owner(byte[] data)
        {
            if (data == null || data.Length <= 50 || data.Length > Max || data[data.Length-1] != 10 || Array.IndexOf<byte>(data, 0) >= 0)
                throw new InvalidDataException();
            var text = new UTF8Encoding(false, true).GetString(data);
            var header = text.Substring(0, Math.Min(1024, text.Length)).Replace("\r\n", "\n");
            if (!header.StartsWith("# Rime user dictionary", StringComparison.Ordinal) ||
                !header.Contains("\n#@/db_name\twanxiang_lite\n")) throw new InvalidDataException();
            var matches = Regex.Matches(text, @"(?m)^#@/user_id\t([A-Za-z0-9_-]{1,80})\r?$");
            if (matches.Count != 1 || matches[0].Index > 1024 ||
                Regex.Matches(text, @"(?m)^#@/db_name\t").Count != 1) throw new InvalidDataException();
            return CheckId(matches[0].Groups[1].Value);
        }

        internal static bool Sync(Pair pair, string user, string deployer)
        {
            string yaml = Encoding.UTF8.GetString(Files.Read(Path.Combine(user, "installation.yaml"), 65536));
            string id = CheckId(Regex.Match(yaml, "(?m)^installation_id:[ \\t]*[\"']?([a-zA-Z0-9_-]+)[\"']?[ \\t]*\\r?$").Groups[1].Value);
            string sync = Path.Combine(user, "sync");
            var custom = Regex.Match(yaml, @"(?m)^sync_dir:[ \t]*(.*)$");
            if (custom.Success)
            {
                var folder = custom.Groups[1].Value.Trim().Trim('"', '\'');
                if (folder.Length != 0 && folder != "sync" &&
                    !String.Equals(Path.GetFullPath(folder.Replace(@"\\", @"\")).TrimEnd('\\'), Path.GetFullPath(sync),
                        StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException();
            }
            string local = Path.Combine(sync, id, Name);
            Files.CheckLink(sync);
            Files.CheckLink(Path.GetDirectoryName(local));
            Files.CheckLink(local);
            byte[] remote = pair.Exchange(null);
            if (remote != null)
            {
                string peer = Owner(remote);
                if (String.Equals(peer, id, StringComparison.OrdinalIgnoreCase)) throw new InvalidDataException();
                string directory = Path.Combine(sync, peer);
                string target = Path.Combine(directory, Name);
                Files.CheckLink(directory);
                Files.CheckLink(target);
                Directory.CreateDirectory(directory);
                if (File.Exists(target) && !String.Equals(Owner(Files.Read(target, Max)),peer,StringComparison.Ordinal))
                    throw new InvalidDataException();
                Files.Atomic(target, remote);
            }

            DateTime before = File.GetLastWriteTimeUtc(local);
            var args = new ProcessStartInfo(deployer, "/sync") {
                WorkingDirectory = Path.GetDirectoryName(deployer), UseShellExecute = false, CreateNoWindow = true
            };
            using (Process proc = Process.Start(args))
            {
                if (!proc.WaitForExit(90000) || proc.ExitCode != 0) throw new MergeError();
            }
            if (!File.Exists(local)) throw new NoScheme();
            if (File.GetLastWriteTimeUtc(local) == before) throw new MergeError();
            Files.CheckLink(local);
            byte[] data = Files.Read(local, Max);
            if (!String.Equals(Owner(data), id, StringComparison.Ordinal)) throw new InvalidDataException();
            pair.Exchange(data);
            return remote != null;
        }
    }
}
