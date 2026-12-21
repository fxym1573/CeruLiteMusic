/**
 * 青听音源 - CeruMusic V3 全功能适配插件 (v4.1)
 *
 * 与青听官方音源清单 music.json 的 7 个平台一一对应：
 *   kw 小窝源(酷我) / kg 小狗源(酷狗) / wy 小云源(网易) / tx 小Q源(QQ)
 *   qs 汽水源 / bili 哔哩哔哩 / mg 小粉源(咪咕)
 * 每个平台注册为独立 provider，CeruMusic 搜索框旁会显示这 7 个平台名；
 * 额外注册 mix 聚合 provider，首页搜索框下拉框与搜索界面一致显示「聚合」。
 *
 * 能力清单（对齐 CeruMusic V3 宿主契约）：
 *   provider tracks.search   - 各平台公开搜索接口
 *   provider tracks.resolve  - 青听网关无损直链（APP_SIGN 自动签名 + ticket 自动刷新）
 *   provider tracks.lyrics   - 逐行歌词
 *   action search.hot / lyrics.get / comments.get / comments.hot
 *   action rank.boards/rank.list / playlist.tags/list/search/detail
 *
 * 网关签名（从 Hermes bundle 逆向）：
 *   signStr = [appId, ts, nonce, METHOD, path, sha256Hex(body)].join('\n')
 *   sign    = HMAC-SHA256(signStr, SECRET).hex()
 */
exports.manifest = {
  manifestVersion: 3,
  id: "qingmusic-v3",
  name: "青听音源",
  version: "4.1.0",
  author: "逆向适配",
  description: "青听音乐 7 平台音源：小窝源/小狗源/小云源/小Q源/汽水源/哔哩哔哩/小粉源。全档位音质+真实大小/无损播放/歌词/评论/排行榜/歌单。",
  engines: { hostApi: "3", logicRuntime: "ceru-js@1" },
  entry: { logic: { module: "main" } },
  configKeys: ["quality", "deviceId"],
  config: { quality: "flac", deviceId: "" },
  uses: {
    permissions: [
      { key: "network", name: "网络访问", reason: "搜索歌曲、签名换取 ticket、解析播放直链、获取歌词/评论/榜单/歌单" }
    ]
  },
  provides: {
    providers: [
      { id: "mix",  name: "聚合",     protocols: ["track", "playlist"], qualities: ["master", "hires", "flac24bit", "flac", "atmos_plus", "atmos", "320k", "128k"], icon: { kind: "emoji", name: "聚" } },
      { id: "kw",   name: "小窝源",   protocols: ["track", "playlist"], qualities: ["master", "hires", "flac24bit", "flac", "atmos_plus", "atmos", "320k", "128k"], icon: { kind: "emoji", name: "窝" } },
      { id: "kg",   name: "小狗源",   protocols: ["track", "playlist"], qualities: ["master", "hires", "flac", "atmos_plus", "atmos", "320k", "128k"], icon: { kind: "emoji", name: "狗" } },
      { id: "wy",   name: "小云源",   protocols: ["track", "playlist"], qualities: ["master", "hires", "flac", "atmos_plus", "atmos", "320k", "128k"], icon: { kind: "emoji", name: "云" } },
      { id: "tx",   name: "小Q源",    protocols: ["track", "playlist"], qualities: ["master", "atmos_plus", "atmos", "320k", "128k"], icon: { kind: "emoji", name: "Q" } },
      { id: "qs",   name: "汽水源",   protocols: ["track", "playlist"], qualities: ["atmos", "hires", "flac", "320k", "128k"], icon: { kind: "emoji", name: "汽" } },
      { id: "bili", name: "哔哩哔哩", protocols: ["track"],             qualities: ["192k"],               icon: { kind: "emoji", name: "B" } },
      { id: "mg",   name: "小粉源",   protocols: ["track"],             qualities: ["128k"],               icon: { kind: "emoji", name: "粉" } }
    ],
    actions: [
      { id: "search.hot", title: "热门搜索" },
      { id: "lyrics.get", title: "歌词" },
      { id: "comments.get", title: "评论" },
      { id: "comments.hot", title: "热门评论" },
      { id: "rank.boards", title: "排行榜" },
      { id: "rank.list", title: "榜单歌曲" },
      { id: "playlist.tags", title: "歌单分类" },
      { id: "playlist.list", title: "热门歌单" },
      { id: "playlist.search", title: "搜索歌单" },
      { id: "playlist.detail", title: "歌单详情" }
    ]
  }
};

var PROVIDER_IDS = ["kw", "kg", "wy", "tx", "qs", "bili", "mg"];
// 聚合源只用于 UI 下拉与跨平台合并；其它界面会跳过 mix。
var AGGREGATE_PROVIDER_ID = "mix";

exports.activate = function (ctx) {
  var http = ctx.http.create({ timeoutMs: 20000 });
  var log = ctx.log;
  var UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36";

  // ============ 网关签名常量（Hermes 逆向）============
  var SECRET = "qm-gw-7c1f4e9a2b8d5360e1a7c4f9b2d8036c";
  var APP_ID = "qingmusic-android";
  // 新青听(v1.4.2)版本号：网关据此放行汽水播放；1.4.1 会被判定为旧客户端返回
  // QISHUI_CLIENT_UNSUPPORTED(503)。与新版 bundle 的 APP_VERSION 保持一致。
  var APP_VERSION = "1.4.2";
  var VERSION_CODE = "25";
  var PACKAGE = "com.qingmusic.changqing";
  var GW_BASE = "https://qt.haitangw.net/v1";
  var DEFAULT_DEVICE_ID = "qingmusic-android-bfb471a654da544f8a271b4abbb36e02";

  // ============ 纯 JS SHA256 / HMAC-SHA256 ============
  var K = [
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
    0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
    0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
    0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
    0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
    0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2
  ];
  function utf8Bytes(str) {
    var out = [];
    for (var i = 0; i < str.length; i++) {
      var c = str.charCodeAt(i);
      if (c < 0x80) out.push(c);
      else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 63));
      else if (c >= 0xd800 && c <= 0xdbff) {
        var c2 = str.charCodeAt(i + 1);
        var cp = 0x10000 + ((c - 0xd800) << 10) + (c2 - 0xdc00); i++;
        out.push(0xf0 | (cp >> 18), 0x80 | ((cp >> 12) & 63), 0x80 | ((cp >> 6) & 63), 0x80 | (cp & 63));
      } else out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
    }
    return out;
  }
  function sha256Bytes(bytes) {
    var H = [0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19];
    var bitLen = bytes.length * 8;
    var padded = bytes.slice();
    padded.push(0x80);
    while (padded.length % 64 !== 56) padded.push(0);
    var hi = Math.floor(bitLen / 4294967296) >>> 0, lo = bitLen >>> 0;
    padded.push((hi >>> 24) & 255, (hi >>> 16) & 255, (hi >>> 8) & 255, hi & 255);
    padded.push((lo >>> 24) & 255, (lo >>> 16) & 255, (lo >>> 8) & 255, lo & 255);
    var rotr = function (x, n) { return ((x >>> n) | (x << (32 - n))) >>> 0; };
    for (var off = 0; off < padded.length; off += 64) {
      var w = new Array(64), t;
      for (t = 0; t < 16; t++) {
        w[t] = ((padded[off+t*4]<<24)|(padded[off+t*4+1]<<16)|(padded[off+t*4+2]<<8)|padded[off+t*4+3])>>>0;
      }
      for (t = 16; t < 64; t++) {
        var s0 = rotr(w[t-15],7)^rotr(w[t-15],18)^(w[t-15]>>>3);
        var s1 = rotr(w[t-2],17)^rotr(w[t-2],19)^(w[t-2]>>>10);
        w[t] = (w[t-16]+s0+w[t-7]+s1)>>>0;
      }
      var a=H[0],b=H[1],c=H[2],d=H[3],e=H[4],f=H[5],g=H[6],h=H[7];
      for (t = 0; t < 64; t++) {
        var S1 = rotr(e,6)^rotr(e,11)^rotr(e,25);
        var ch = (e&f)^((~e)&g);
        var t1 = (h+S1+ch+K[t]+w[t])>>>0;
        var S0 = rotr(a,2)^rotr(a,13)^rotr(a,22);
        var maj = (a&b)^(a&c)^(b&c);
        var t2 = (S0+maj)>>>0;
        h=g;g=f;f=e;e=(d+t1)>>>0;d=c;c=b;b=a;a=(t1+t2)>>>0;
      }
      H[0]=(H[0]+a)>>>0;H[1]=(H[1]+b)>>>0;H[2]=(H[2]+c)>>>0;H[3]=(H[3]+d)>>>0;
      H[4]=(H[4]+e)>>>0;H[5]=(H[5]+f)>>>0;H[6]=(H[6]+g)>>>0;H[7]=(H[7]+h)>>>0;
    }
    var hex = "";
    for (var i = 0; i < 8; i++) { var s = H[i].toString(16); while (s.length < 8) s = "0" + s; hex += s; }
    return hex;
  }
  function sha256Hex(str) { return sha256Bytes(utf8Bytes(str)); }
  function hmacSha256Hex(key, msg) {
    var BLOCK = 64, i;
    var kb = utf8Bytes(key);
    if (kb.length > BLOCK) {
      var h = sha256Bytes(kb); kb = [];
      for (i = 0; i < h.length; i += 2) kb.push(parseInt(h.substr(i, 2), 16));
    }
    while (kb.length < BLOCK) kb.push(0);
    var ipad = [], opad = [];
    for (i = 0; i < BLOCK; i++) { ipad.push(kb[i]^0x36); opad.push(kb[i]^0x5c); }
    var ih = sha256Bytes(ipad.concat(utf8Bytes(msg))), ihb = [];
    for (i = 0; i < ih.length; i += 2) ihb.push(parseInt(ih.substr(i, 2), 16));
    return sha256Bytes(opad.concat(ihb));
  }
  function randomHex16() {
    var s = "";
    for (var i = 0; i < 16; i++) {
      var h = Math.floor(Math.random() * 256).toString(16);
      s += h.length < 2 ? "0" + h : h;
    }
    return s;
  }
  // V3 沙箱内置 @ceru/crypto（纯 JS MD5），供咪咕搜索签名使用。
  // 老宿主没有该模块时返回空串，搜索会明确失败而不是白屏。
  function md5Hex(text) {
    var crypto = (typeof window !== "undefined" && window.__ceruRequire)
      ? window.__ceruRequire("@ceru/crypto") : null;
    if (!crypto || !crypto.createHash) return "";
    return String(crypto.createHash("md5").update(String(text == null ? "" : text)).digest("hex") || "").toLowerCase();
  }
  function extractPath(url) {
    var s = String(url || "");
    if (s.indexOf("://") >= 0) s = s.slice(s.indexOf("://") + 3);
    var i = s.indexOf("/");
    if (i < 0) return "";
    s = s.slice(i);
    if (s.indexOf("#") >= 0) s = s.slice(0, s.indexOf("#"));
    if (s.indexOf("?") >= 0) s = s.slice(0, s.indexOf("?"));
    return s || "";
  }
  function buildAuthHeaders(method, url, bodyStr, deviceId) {
    var ts = String(Date.now()), nonce = randomHex16();
    var signStr = [APP_ID, ts, nonce, String(method || "GET").toUpperCase(), extractPath(url), sha256Hex(bodyStr || "")].join("\n");
    return {
      "X-Qing-App-Id": APP_ID,
      "X-Qing-App-Version": APP_VERSION,
      "X-Qing-App-Version-Code": VERSION_CODE,
      "X-Qing-App-Package": PACKAGE,
      "X-Qing-Device-Id": deviceId,
      "X-Qing-Ts": ts,
      "X-Qing-Nonce": nonce,
      "X-Qing-Sign": hmacSha256Hex(SECRET, signStr)
    };
  }

  // ============ 通用工具 ============
  function asObj(value) {
    if (value == null) return {};
    if (typeof value === "object") return value;
    var text = String(value);
    try { return JSON.parse(text); } catch (e) {}
    try { return JSON.parse(text.replace(/'/g, '"').replace(/&nbsp;/g, " ")); } catch (e) {}
    return {};
  }
  function cleanText(v) { return String(v == null ? "" : v).replace(/&nbsp;/g, " ").replace(/<[^>]*>/g, "").replace(/\s+/g, " ").trim(); }
  function httpsUrl(v) {
    var s = cleanText(v);
    if (!s) return "";
    if (/^https?:\/\//i.test(s)) return s.replace(/^http:\/\//i, "https://");
    if (/^\/\//.test(s)) return "https:" + s;
    if (/^\d+\//.test(s)) return "https://img1.kuwo.cn/star/albumcover/" + s;
    return "";
  }
  function num(v, fallback) { var n = Number(v); return isFinite(n) && n > 0 ? n : (fallback || 0); }
  function failure(code, message, retryable) {
    return { ok: false, failure: { code: String(code || "UNKNOWN_ERROR"), message: String(message || "请求失败"), retryable: !!retryable } };
  }
  function emptyPage() { return { items: [], nextCursor: null, totalEstimate: 0 }; }
  function pageOf(items, total) { return { items: items.filter(Boolean), nextCursor: null, totalEstimate: num(total, items.length) }; }
  // 支持翻页的结果：根据本页条数/总数/页码生成 nextCursor，供宿主按「各线路最多加载页数」翻页
  function pagedResult(items, total, pageNo, limit) {
    var clean = items.filter(Boolean);
    var t = num(total, clean.length);
    var next = null;
    // 只要本页拿满且已取数量未达总数，就给出下一页游标；宿主会用 maxPages 限制实际翻页数
    var loaded = pageNo * limit;
    if (clean.length >= limit && (!t || loaded < t)) next = String(pageNo + 1);
    return { items: clean, nextCursor: next, totalEstimate: t };
  }

  // 各平台可用音质（CeruMusic QualityLabel 体系，从高到低）
  // 完整档位：master(母带)/flac24bit(24bit无损)/hires(Hi-Res)/flac(无损)/atmos_plus(全景声+)/atmos(全景声)/320k(超高)/128k(标准)
  function qualitiesFor(source) {
    if (source === "bili") return ["192k"];
    // 青听网关 mg 仅 standard 可解析，其余档位实测 503，故只暴露 128k 避免选了放不出
    if (source === "mg") return ["128k"];
    // 青听 App 汽水平台实际 5 档（MMKV 缓存 searchSourceCatalog.levels 实测）：
    // standard/exhigh/lossless/hires/atmos，对应 128k/320k/flac/hires/atmos。
    if (source === "qs") return ["atmos", "hires", "flac", "320k", "128k"];
    // tx 网关仅 standard/exhigh/master/atmos/atmos_plus/sur/dolby/vinyl 可用，lossless/hires 为 503
    if (source === "tx") return ["master", "atmos_plus", "atmos", "320k", "128k"];
    // kw/kg/wy 网关全档位可用
    return ["master", "hires", "flac24bit", "flac", "atmos_plus", "atmos", "320k", "128k"];
  }

  // 青听网关 level -> CeruMusic quality value
  function levelToValue(level) {
    var l = String(level || "").toLowerCase();
    if (l === "standard") return "128k";
    if (l === "exhigh" || l === "hq") return "320k";
    if (l === "lossless" || l === "ape" || l === "wav" || l === "clear") return "flac";
    if (l === "flac32bit") return "flac24bit";
    if (l === "hires" || l === "jyeffect" || l === "sky") return "hires";
    if (l === "master" || l === "jymaster" || l === "vinyl") return "master";
    if (l === "atmos" || l === "dolby") return "atmos";
    if (l === "atmos_plus" || l === "sur") return "atmos_plus";
    if (l === "bili192") return "192k";
    if (l === "64k") return "64k";
    if (l === "aac_164") return "128k";
    if (l === "aac_224" || l === "mp3_32") return "320k";
    return "";
  }

  // 解析 "4.97MB" / "26.3Mb" -> 字节数
  function sizeToBytes(text) {
    var m = String(text || "").match(/([0-9.]+)\s*([kmgt]?)b?/i);
    if (!m) return 0;
    var n = parseFloat(m[1]);
    if (!isFinite(n) || n <= 0) return 0;
    var unit = (m[2] || "").toLowerCase();
    var mul = unit === "g" ? 1073741824 : unit === "m" ? 1048576 : unit === "k" ? 1024 : 1;
    return Math.round(n * mul);
  }

  // 从酷我 N_MINFO/MINFO 解析音质大小。
  // 档位判定完全照青听原版：按 format 原文（大写）区分 ZPGA201/ZPGA501/ZPLY/AC4，
  // 而不是按 bitrate —— mflac 系列码率都 >20000，按 bitrate 会全挤到母带一档。
  // 形如 level:zply,bitrate:20900,format:mflac,size:143.32Mb;level:ff,bitrate:2000,format:flac,size:26.02Mb
  var KW_FORMAT_LEVEL = [
    { re: /ZPGA201/, value: "atmos" },       // 蝰蛇全景声 FLAC
    { re: /ZPGA501/, value: "atmos_plus" },  // 沉浸臻品 2.0
    { re: /ZPLY/, value: "master" },         // 超清母带
    { re: /AC4|DDJOC|DOLBY|DD[4-7]/, value: "atmos_plus" }, // 杜比/沉浸臻品系列
    { re: /FLAC24BIT|HIRES|(^|\|)HR(\||$)/, value: "hires" },
    { re: /ALFLAC|FLAC/, value: "flac" },
    { re: /MP3H|MP3320|OGG192|OGG300/, value: "320k" },
    { re: /MP3|OGG|WMA/, value: "128k" },
    { re: /AAC/, value: "128k" }
  ];
  function parseKuwoQualitySizes(minfo) {
    var sizes = {}, labels = {}, sizeLabels = {}, allowed = {};
    qualitiesFor("kw").forEach(function (v) { allowed[v] = 1; });
    var cands = [];
    String(minfo || "").split(";").forEach(function (seg) {
      var bitrate = (seg.match(/bitrate:([0-9]+)/i) || [])[1];
      var format = (seg.match(/format:([a-z0-9]+)/i) || [])[1] || "";
      var level = (seg.match(/level:([a-z0-9]+)/i) || [])[1] || "";
      var size = (seg.match(/size:([0-9a-z.]+)/i) || [])[1] || "";
      var b = num(bitrate, 0);
      // 青听把 level 也当格式串匹配（zpga201/zpga501/zply/bcms 是 level 值），
      // 而 mflac 只是编码格式，无法区分档位。所以判定串用 level + format 一起。
      var fl = (level + "|" + format).toUpperCase();
      var value = "";
      for (var i = 0; i < KW_FORMAT_LEVEL.length; i++) {
        if (KW_FORMAT_LEVEL[i].re.test(fl)) { value = KW_FORMAT_LEVEL[i].value; break; }
      }
      // mp3/ogg 用 bitrate 细分 320k / 128k（N_MINFO 里 format 只有 mp3，不分 MP3H）
      if (value === "128k" && b >= 300) value = "320k";
      // format 无法识别时按 bitrate 兜底（避免某些版本只给 level/bitrate）
      if (!value) {
        if (b >= 20000) value = "master";
        else if (b >= 4000) value = "hires";
        else if (b >= 2000) value = "flac";
        else if (b >= 300) value = "320k";
        else if (b > 0) value = "128k";
      }
      if (!value || !allowed[value]) return;
      var parsed = sizeToBytes(size);
      // size 是占位值（如 zpMb）时跳过，避免用码率估算出假的巨大体积
      if (size && !parsed) return;
      var bytes = parsed || (b > 0 ? Math.round(b * 1000 * 180 / 8) : 0);
      if (bytes <= 0) return;
      // 同一档位选字节数最大的候选（母带段里 zply 最大，能代表该档位）
      cands.push({ value: value, bytes: bytes, sizeText: size, score: bytes });
    });
    var best = {};
    cands.forEach(function (c) {
      if (best[c.value] && best[c.value].score >= c.score) return;
      best[c.value] = c;
    });
    Object.keys(best).forEach(function (v) {
      var c = best[v];
      sizes[v] = c.bytes;
      sizeLabels[v] = cleanText(c.sizeText) || (Math.round(c.bytes / 1048576 * 100) / 100 + "MB");
      labels[v] = QUALITY_LABELS[v] || v;
    });
    return { sizes: sizes, labels: labels, sizeLabels: sizeLabels };
  }

  // music.pay 的 N_MINFO 才有母带/HiRes 等完整档位；search.kuwo.cn 的 MINFO 只有基础档。
  // 按 rid 批量查询，返回 { rid: {sizes,labels,sizeLabels} }。
  function fetchKuwoQualityByRids(rids) {
    var out = {};
    var ids = [];
    rids.forEach(function (rid) {
      var r = cleanText(rid);
      if (r && ids.indexOf(r) < 0) ids.push(r);
    });
    if (!ids.length) return Promise.resolve(out);
    var url = "http://musicpay.kuwo.cn/music.pay?op=query&action=play&ids=" + encodeURIComponent(ids.join(","));
    return http.get(url, { headers: {
      "User-Agent": "Mozilla/5.0 (Windows NT 6.1) AppleWebKit/537.36 Chrome/37.0 Safari/537.36",
      "X-Forwarded-For": "1.0.1.114",
      "X-Real-Ip": "1.0.1.114"
    } }).then(function (resp) {
      var data = asObj(resp);
      var songs = data.songs || [];
      if (!Array.isArray(songs)) songs = [songs];
      songs.forEach(function (s) {
        var rid = cleanText(s && (s.id || s.rid));
        if (!rid) return;
        // 优先 N_MINFO（含母带），缺失时回退 MINFO
        var q = parseKuwoQualitySizes(s.N_MINFO || s.MINFO || "");
        if (Object.keys(q.sizes).length) out[rid] = q;
      });
      return out;
    }).catch(function () { return out; });
  }

  // 通过青听官方接口获取各平台音质大小
  function fetchQualitySizes(source, rid) {
    var url = "";
    if (source === "tx") url = "https://music.haitangw.cc/kgqq/get_qualitysize.php/?id=" + encodeURIComponent(rid) + "&platform=qq";
    else if (source === "kg") url = "https://music.haitangw.cc/kgqq/get_qualitysize.php/?id=" + encodeURIComponent(rid) + "&platform=kg";
    else if (source === "wy") url = "https://music.haitangw.cc/wy/getwy_quality_size.php?id=" + encodeURIComponent(rid);
    else return Promise.resolve({ sizes: {}, sizeLabels: {}, labels: {} });
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://music.haitangw.cc/" } }).then(function (resp) {
      var data = asObj(resp);
      var list = (data.data && data.data.qualities) || [];
      if (!Array.isArray(list)) list = [];
      var sizes = {}, sizeLabels = {}, labels = {}, values = [];
      list.forEach(function (q) {
        if (!q) return;
        var level = cleanText(q.level).toLowerCase();
        if (!level) return;
        // 档位 value 直接用网关原生 level，保证 sky/jyeffect/hires/jymaster 等各占一档
        var value = level;
        if (values.indexOf(value) < 0) values.push(value);
        var bytes = num(q.size_bytes, 0) || sizeToBytes(q.size);
        if (bytes > 0) {
          sizes[value] = bytes;
          sizeLabels[value] = cleanText(q.size) || (Math.round(bytes / 1048576 * 100) / 100 + "MB");
        }
        // 显示名：接口原文优先（青听原版文案），不可用档位也保留名称
        var label = cleanText(q.quality);
        if (label && label.indexOf("暂无") < 0) labels[value] = label;
      });
      return { sizes: sizes, sizeLabels: sizeLabels, labels: labels, values: values };
    }).catch(function (e) {
      log.info("[qingmusic] " + source + " 音质档位查询失败: " + e);
      return { sizes: {}, sizeLabels: {}, labels: {}, values: [] };
    });
  }

  // 音质值 -> 青听网关 level
  // 动态档位直接用网关原生 level（standard/exhigh/lossless/hires/sky/jyeffect/jymaster/...），需原样透传；
  // 同时兼容 CeruMusic 标准 value（128k/flac/master/...），保证旧缓存、播放设置、其它插件不受影响。
  var NATIVE_LEVELS = {
    standard: 1, exhigh: 1, hq: 1, lossless: 1, ape: 1, wav: 1, clear: 1,
    flac32bit: 1, hires: 1, jyeffect: 1, sky: 1, jymaster: 1, vinyl: 1,
    atmos: 1, dolby: 1, atmos_plus: 1, sur: 1, bili192: 1,
    "64k": 1, aac_164: 1, aac_224: 1, mp3_32: 1
  };
  function gatewayLevel(source, q) {
    var v = String(q || "").toLowerCase();
    if (source === "bili") return "bili192";
    if (source === "mg") return "standard";
    var lvl;
    if (NATIVE_LEVELS[v]) {
      // 网关原生 level 原样透传；master 别名归一到 jymaster（网关不认 master）
      lvl = v === "master" ? "jymaster" : v;
    } else if (v === "master") lvl = "jymaster";
    else if (v === "flac24bit") lvl = "hires";
    else if (v === "hi-res") lvl = "hires";
    else if (v === "flac" || v === "sq") lvl = "lossless";
    else if (v === "320k") lvl = "exhigh";
    else if (v === "128k" || v === "192k" || v === "256k") lvl = "standard";
    else lvl = "lossless";
    // QQ 网关 lossless/hires/sky/jyeffect/flac32bit 返回 503，降级为 exhigh；master/atmos 系列实测可用
    if (source === "tx" && /^(lossless|hires|sky|jyeffect|flac32bit)$/.test(lvl)) lvl = "exhigh";
    return lvl;
  }

  // CeruMusic quality value -> 青听原始档位显示名（插件自定义 qualityLabels）
  var QUALITY_LABELS = {
    // CeruMusic 标准 value（兼容旧缓存 / 播放设置）
    master: "超清母带 Master",
    flac24bit: "24bit 无损",
    hires: "Hi-Res 无损音质",
    flac: "无损音质 FLAC",
    atmos_plus: "臻品全景声 FLAC",
    atmos: "蝰蛇全景声 FLAC",
    "320k": "超高音质 MP3",
    "128k": "标准音质 MP3",
    "192k": "高品质音质",
    // 青听网关原生 level（动态档位 value，接口原文缺失时兜底）
    standard: "标准音质 MP3",
    exhigh: "超高音质 MP3",
    lossless: "无损音质 FLAC",
    sky: "沉浸全景声 FLAC",
    jyeffect: "高清臻音 FLAC",
    jymaster: "超清母带 FLAC",
    vinyl: "黑胶品质 FLAC",
    dolby: "杜比全景声",
    sur: "臻品全景声"
  };

  // 统一构造宿主 V3Track（字段层级严格对齐 V3Track.fromJson）
  // qInfo: { sizes:{value:bytes}, sizeLabels:{value:"4.97MB"}, labels:{value:"无损音质 FLAC"} }
  function makeTrack(id, title, artist, album, pic, durationSec, source, qInfo) {
    var rid = String(id || "").trim();
    if (!rid) return null;
    source = source || "kw";
    var artistText = cleanText(artist);
    var artists = artistText ? artistText.split(/[、,，\/]/).map(function (x) { return x.trim(); }).filter(Boolean) : [];
    // 档位完全按接口返回动态生成：value 用网关原生 level，保证每个档位唯一、不被去重合并
    var info = asObj(qInfo);
    var sizes = asObj(info.sizes), labels = asObj(info.labels), sizeLabels = asObj(info.sizeLabels);
    var values = Array.isArray(info.values) ? info.values.slice() : [];
    if (!values.length) values = Object.keys(sizes).filter(function (v) { return num(sizes[v], 0) > 0; });
    if (!values.length) values = qualitiesFor(source);
    var qualities = values;
    // 显示名：接口原文优先，其次插件内置映射，最后 value 本身
    var displayLabels = {};
    qualities.forEach(function (v) { displayLabels[v] = labels[v] || QUALITY_LABELS[v] || v; });
    var durationMs = num(durationSec, 0) * 1000;
    var artwork = httpsUrl(pic);
    return {
      ref: { providerId: source, kind: "track", id: rid, data: { source: source, rid: rid, title: cleanText(title), artist: artistText, name: cleanText(title), singer: artistText } },
      title: cleanText(title) || ("曲目 " + rid),
      subtitle: artistText || "未知歌手",
      artists: artists,
      albumTitle: cleanText(album),
      durationMs: durationMs,
      playable: true,
      capabilities: ["resolve", "lyrics", "comments"],
      metadata: {
        artworkUrl: artwork,
        qualities: qualities,
        qualitySizes: sizes,
        qualitySizeLabels: sizeLabels,
        qualityLabels: displayLabels,
        artists: artists,
        durationMs: durationMs,
        album: { title: cleanText(album) }
      }
    };
  }

  // ============ ticket 自动签名 ============
  var cachedTicket = "", cachedExpiry = 0;
  function getDeviceId() {
    return Promise.resolve(ctx.config.get()).then(function (c) {
      var d = cleanText(c && c.deviceId);
      return d || DEFAULT_DEVICE_ID;
    });
  }
  function fetchTicket(deviceId) {
    var url = GW_BASE + "/gateway/ticket";
    var bodyStr = JSON.stringify({ deviceId: deviceId, appVersion: APP_VERSION, platform: "android" });
    var headers = buildAuthHeaders("POST", url, bodyStr, deviceId);
    headers["Content-Type"] = "application/json";
    headers["Accept"] = "application/json";
    headers["User-Agent"] = UA;
    return http.post(url, { headers: headers, body: bodyStr }).then(function (resp) {
      var data = asObj(resp);
      var tk = data && data.ticket;
      if (!tk) throw new Error("gateway/ticket 未返回 ticket: " + JSON.stringify(data).slice(0, 200));
      cachedTicket = tk;
      var exp = num(data.expiresAt, 0);
      if (exp > 0 && exp < 1000000000000) exp *= 1000;
      cachedExpiry = (exp || (Date.now() + 12 * 3600 * 1000)) - 5 * 60 * 1000;
      log.info("[qingmusic] ticket 已刷新");
      return tk;
    });
  }
  function getTicket(force) {
    if (!force && cachedTicket && Date.now() < cachedExpiry) return Promise.resolve(cachedTicket);
    return getDeviceId().then(fetchTicket);
  }

  // ============ 各平台搜索 ============
  // kw 小窝源：酷我
  function searchKuwo(keyword, pageNo, limit) {
    var pn = Math.max(0, pageNo - 1) * limit;
    var url = "http://search.kuwo.cn/r.s?all=" + encodeURIComponent(keyword) +
      "&ft=music&itemset=web_2013&client=kt&pn=" + pn + "&rn=" + limit +
      "&rformat=json&encoding=utf8";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp);
      var list = data.abslist || [];
      if (!Array.isArray(list)) list = [list];
      var rows = [], seen = {}, rids = [];
      list.forEach(function (s) {
        var rid = String(s.MUSICRID || s.rid || "").replace(/^MUSIC_/, "");
        if (!rid || seen[rid]) return;
        seen[rid] = 1;
        rows.push({ rid: rid, s: s });
        rids.push(rid);
      });
      // 批量补查 music.pay 的完整档位（母带/HiRes），失败则回退搜索结果自带的 MINFO
      return fetchKuwoQualityByRids(rids).then(function (byRid) {
        var items = [];
        rows.forEach(function (row) {
          var s = row.s, rid = row.rid;
          var pic = cleanText(s.web_albumpic_short || s.pic || "").split(",")[0];
          var qinfo = byRid[rid] || parseKuwoQualitySizes(s.N_MINFO || s.MINFO || "");
          var t = makeTrack(rid, s.NAME || s.SONGNAME, s.ARTIST, s.ALBUM, pic, s.DURATION, "kw", qinfo);
          if (t) items.push(t);
        });
        return pagedResult(items, num(data.TOTAL, items.length), pageNo, limit);
      });
    });
  }

  // kg 小狗源：酷狗
  function searchKugou(keyword, pageNo, limit) {
    // platform=WebPlayer 让酷狗按"原版优先"排序（与青听 AndroidFilter 行为一致）。
    // 不加此参数时酷狗默认返回 Live/翻唱/加长版优先，搜"起风了"前几条全是演唱会版本。
    var url = "https://songsearch.kugou.com/song_search_v2?keyword=" + encodeURIComponent(keyword) +
      "&page=" + pageNo + "&pagesize=" + limit + "&platform=WebPlayer";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://www.kugou.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var list = (data.data && data.data.lists) || [];
      if (!Array.isArray(list)) list = [];
      var unique = [], seen = {};
      list.forEach(function (s) {
        var hash = cleanText(s.HQFileHash || s.FileHash || s.SongHash || s.rid);
        if (!hash || seen[hash]) return;
        seen[hash] = 1;
        unique.push(s);
      });
      return Promise.all(unique.map(function (s) {
        var hash = cleanText(s.HQFileHash || s.FileHash || s.SongHash || s.rid);
        var name = cleanText(s.SongName || s.FileName || s.songname);
        // 酷狗搜索结果无直接封面 URL，但 Image 字段带 {size} 占位符，替换后即为可用封面
        var pic = cleanText(s.AlbumImage || "");
        if (!pic) pic = cleanText(s.Image || "").replace(/\{size\}/g, "300");
        // 搜索阶段不逐条查档位大小：那是下载弹窗 track.quality-sizes 的职责。
        // makeTrack 无 qInfo 时自动用 qualitiesFor(source) 列出全部档位名称，显著加速聚合搜索。
        return makeTrack(hash, name, s.ArtistName || s.SingerName || s.artist,
          s.AlbumName || s.album, pic, s.Duration || s.HQDuration, "kg");
      })).then(function (items) {
        return pagedResult(items, num(data.data && data.data.total, items.length), pageNo, limit);
      });
    });
  }

  // wy 小云源：网易云
  // 搜索接口新版只返回 album.picId，不再返回 picUrl；需批量调 /api/song/detail 换取真实封面
  function fetchNeteaseArtworks(ids) {
    var map = {};
    if (!ids || !ids.length) return Promise.resolve(map);
    var url = "https://music.163.com/api/song/detail?ids=[" + ids.join(",") + "]";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://music.163.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var songs = data.songs || [];
      if (!Array.isArray(songs)) songs = [];
      songs.forEach(function (s) {
        var album = s.album || {};
        var pic = cleanText(album.picUrl || album.pic || "");
        if (s.id && pic) map[String(s.id)] = httpsUrl(pic);
      });
      return map;
    }).catch(function (e) { log.error("[qingmusic] 网易云封面失败: " + e); return map; });
  }
  function searchNetease(keyword, pageNo, limit) {
    var offset = Math.max(0, pageNo - 1) * limit;
    var url = "https://music.163.com/api/search/get/web?s=" + encodeURIComponent(keyword) +
      "&type=1&offset=" + offset + "&limit=" + limit;
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://music.163.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var list = (data.result && data.result.songs) || [];
      if (!Array.isArray(list)) list = [];
      var ids = list.map(function (s) { return s.id; }).filter(Boolean);
      return fetchNeteaseArtworks(ids).then(function (artworks) {
        return Promise.all(list.map(function (s) {
          var artists = (s.artists || s.ar || []).map(function (a) { return a.name; }).join("、");
          var album = s.album || s.al || {};
          var pic = artworks[String(s.id)] || cleanText(album.picUrl || album.pic || "");
          // 档位大小推迟到下载弹窗补查；此处用默认档位名称即可，避免逐条 qualitysize 请求。
          var t = makeTrack(s.id, s.name, artists, album.name, pic, 0, "wy");
          if (t && num(s.duration, 0)) { t.durationMs = num(s.duration); t.metadata.durationMs = num(s.duration); }
          return t;
        })).then(function (items) {
          return pagedResult(items, num(data.result && data.result.songCount, items.length), pageNo, limit);
        });
      });
    });
  }

  // tx 小Q源：QQ 音乐
  // c.y.qq.com 常返回空，改用更稳定的 soso.music.qq.com，失败再回退原接口
  function searchQQOnce(url) {
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://y.qq.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var song = (data.data && data.data.song) || {};
      var list = song.list || [];
      if (!Array.isArray(list)) list = [];
      return { song: song, list: list };
    });
  }
  function searchQQ(keyword, pageNo, limit) {
    var primary = "https://soso.music.qq.com/fcgi-bin/search_cp?w=" + encodeURIComponent(keyword) +
      "&format=json&p=" + pageNo + "&n=" + limit + "&t=0&aggr=1&cr=1&catZhida=1&platform=yqq.json";
    var fallback = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=" + encodeURIComponent(keyword) +
      "&format=json&p=" + pageNo + "&n=" + limit;
    return searchQQOnce(primary).then(function (res) {
      if (!res.list.length) return searchQQOnce(fallback);
      return res;
    }).catch(function () { return searchQQOnce(fallback); }).then(function (res) {
      var song = res.song, list = res.list;
      // 搜索阶段不逐条查档位大小（推迟到下载弹窗 track.quality-sizes），用默认档位名称即可。
      return Promise.all(list.map(function (s) {
        var singers = (s.singer || []).map(function (a) { return a.name; }).join("、");
        var pic = s.albummid ? ("https://y.qq.com/music/photo_new/T002R300x300M000" + s.albummid + ".jpg") : "";
        return makeTrack(s.songmid, s.songname, singers, s.albumname, pic, s.interval, "tx");
      })).then(function (items) {
        return pagedResult(items, num(song.totalnum, items.length), pageNo, limit);
      });
    });
  }

  // ============ mg 小粉源：咪咕官方搜索（青听 A_music_3.6.1 签名） ============
  // sign = md5(keyword + 固定串 + 固定盐 + deviceId + timestamp)，已用抓包样本验证一致。
  var MIGU_SIGN_MD5 = "6cdc72a439cef99a3418d2a78aa28c73";
  var MIGU_SIGN_SALT = "yyapp2d16148780a1dcc7408e06336b98cfd50";
  var MIGU_DEVICE_ID = "963B7AA0D21511ED807EE5846EC87D20";
  var MIGU_UA = "Mozilla/5.0 (Linux; U; Android 11.0.0; zh-cn; MI 11 Build/OPR1.170623.032) AppleWebKit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30";

  function miguDurationSec(value) {
    var n = Number(value);
    if (isFinite(n) && n > 0) return n > 10000 ? Math.round(n / 1000) : Math.round(n);
    var m = String(value || "").match(/^(\d+):(\d{1,2})(?::(\d{1,2}))?$/);
    if (m) return parseInt(m[1], 10) * 60 + parseInt(m[2], 10) + (m[3] ? parseInt(m[3], 10) / 60 : 0);
    return 0;
  }
  function miguArtwork(item) {
    var p = cleanText(item && (item.img3 || item.img2 || item.img1));
    if (!p) return "";
    if (/^https?:\/\//i.test(p)) return httpsUrl(p);
    if (/^\/\//.test(p)) return "https:" + p;
    return httpsUrl("http://d.musicapp.migu.cn" + (p.charAt(0) === "/" ? "" : "/") + p);
  }
  // 汽水(qs)上游接口（搜索/榜单/网关 resolve）都不返回文件大小，但下载弹窗需要展示档位大小。
  // 用「档位标称码率 × 时长」估算字节数：标准 128kbps、超高 320kbps、无损约 840kbps
  // （实测 256 秒无损 ≈ 26.7MB，即 ~836kbps）。Hi-Res/全景声按无损的 ~1.24/1.25 倍
  // （网关直链实测：hires/atmos 体积约为 lossless 的 1.24/1.25 倍）。误差因曲而异，
  // 仅作量级参考，优于“未知大小”。
  function qishuiQualityInfo(durationSec) {
    var sec = num(durationSec, 0);
    var rates = [["128k", 16000], ["320k", 40000], ["flac", 105000], ["hires", 130000], ["atmos", 131000]];
    var sizes = {}, sizeLabels = {}, labels = {}, values = [];
    if (sec > 0) rates.forEach(function (r) {
      var bytes = Math.round(sec * r[1]);
      sizes[r[0]] = bytes;
      sizeLabels[r[0]] = (Math.round(bytes / 1048576 * 100) / 100) + "MB";
      labels[r[0]] = QUALITY_LABELS[r[0]] || r[0];
      values.push(r[0]);
    });
    return { sizes: sizes, sizeLabels: sizeLabels, labels: labels, values: values };
  }
  // 青听网关 mg 仅 standard 可解析（其它 level 实测 503），因此只暴露真正能播放的 128k 档位。
  function miguQualityInfo(item) {
    var sizes = {}, sizeLabels = {}, labels = {};
    var formats = (item && item.audioFormats) || [];
    if (!Array.isArray(formats)) formats = [];
    formats.forEach(function (f) {
      if (!f || String(f.formatType) !== "PQ") return;
      var bytes = num(f.asize, num(f.isize, 0));
      if (bytes <= 0) return;
      sizes["128k"] = bytes;
      sizeLabels["128k"] = (Math.round(bytes / 1048576 * 100) / 100) + "MB";
      labels["128k"] = QUALITY_LABELS["128k"];
    });
    return { sizes: sizes, labels: labels, sizeLabels: sizeLabels, values: Object.keys(sizes) };
  }
  function searchMigu(keyword, pageNo, limit) {
    var ts = String(Date.now());
    var sign = md5Hex(keyword + MIGU_SIGN_MD5 + MIGU_SIGN_SALT + MIGU_DEVICE_ID + ts);
    if (!sign) return Promise.reject(new Error("宿主不支持 MD5，无法生成咪咕搜索签名"));
    var switchJson = JSON.stringify({
      song: 1, album: 0, singer: 0, tagSong: 1,
      mvSong: 0, bestShow: 1, songlist: 0, lyricSong: 0
    });
    // 宿主 pageNo 从 1 开始，咪咕接口从 0 开始
    var url = "https://jadeite.migu.cn/music_search/v3/search/searchAll?isCorrect=0&isCopyright=1&searchSwitch=" +
      encodeURIComponent(switchJson) + "&pageSize=" + limit + "&text=" + encodeURIComponent(keyword) +
      "&pageNo=" + Math.max(0, pageNo - 1) + "&sort=0&sid=USS";
    var headers = {
      uiVersion: "A_music_3.6.1",
      deviceId: MIGU_DEVICE_ID,
      timestamp: ts,
      sign: sign,
      channel: "0146921",
      "User-Agent": MIGU_UA
    };
    return http.get(url, { headers: headers }).then(function (resp) {
      var data = asObj(resp);
      if (String(data.code) !== "000000") throw new Error("咪咕搜索失败: " + (cleanText(data.info) || data.code));
      var groups = (data.songResultData && data.songResultData.resultList) || [];
      if (!Array.isArray(groups)) groups = [];
      var seen = {}, items = [];
      groups.forEach(function (group) {
        if (!Array.isArray(group)) return;
        group.forEach(function (s) {
          if (!s) return;
          var songId = cleanText(s.songId || s.id);
          var copyrightId = cleanText(s.copyrightId);
          if (!songId || (copyrightId && seen[copyrightId])) return;
          if (copyrightId) seen[copyrightId] = 1;
          var artists = Array.isArray(s.singerList)
            ? s.singerList.map(function (a) { return cleanText(a && a.name); }).filter(Boolean).join("、")
            : cleanText(s.singer);
          var track = makeTrack(
            songId, cleanText(s.name || s.songName), artists, cleanText(s.album),
            miguArtwork(s), miguDurationSec(s.duration), "mg", miguQualityInfo(s)
          );
          if (!track) return;
          // 透传原生歌词直链与咪咕侧 ID，供 lyrics/resolve 使用
          track.ref.data.copyrightId = copyrightId;
          track.ref.data.contentId = cleanText(s.contentId);
          track.ref.data.lrcUrl = cleanText(s.lrcUrl || s.lyricUrl);
          items.push(track);
        });
      });
      return pagedResult(items, num(data.songResultData && data.songResultData.totalCount, items.length), pageNo, limit);
    });
  }

  // ============ qs 汽水源：火山引擎公开搜索（青听原版同款接口） ============
  // 接口无需签名，翻页靠服务端返回的 search_params 游标，不靠页码。
  // 播放：新青听(v1.4.2)网关已放行汽水 /music/resolve-url，走通用 gatewayLevel 映射即可拿到
  // douyinvod.com 真实音频直链（standard/exhigh/lossless 分别对应 128k/320k/flac）。
  var QISHUI_SEARCH_URL = "https://api-vehicle.volcengine.com/v2/search/type";
  var QISHUI_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36";
  // 宿主 cursor 兼容两种：普通平台是数字页码；汽水是 "qs|页码|服务端游标"。
  function qishuiCursor(cursor) {
    var raw = String(cursor == null ? "" : cursor);
    if (raw.indexOf("qs|") !== 0) return { pageNo: Math.max(1, num(raw, 1) || 1), token: "" };
    var parts = raw.slice(3).split("|");
    var token = parts.slice(1).join("|");
    try { token = decodeURIComponent(token); } catch (e) {}
    return { pageNo: Math.max(1, num(parts[0], 1) || 1), token: token };
  }
  function searchQishui(keyword, pageNo, limit, cursorToken) {
    var params = {
      keyword: keyword,
      search_type: "music",
      search_source: "qishui",
      limit: String(limit)
    };
    if (cursorToken) params.search_params = cursorToken;
    var url = QISHUI_SEARCH_URL + "?" + Object.keys(params).map(function (k) {
      return encodeURIComponent(k) + "=" + encodeURIComponent(params[k]);
    }).join("&");
    return http.get(url, { headers: { "User-Agent": QISHUI_UA, "Accept": "application/json" } }).then(function (resp) {
      var body = asObj(resp);
      if (Number(body.errno) !== 0 || !Array.isArray(body.data && body.data.list)) {
        throw new Error("汽水搜索暂不可用: " + (cleanText(body.msg) || body.errno));
      }
      var data = body.data, items = [];
      data.list.forEach(function (s) {
        if (!s || s.source !== "qishui" || typeof s.item_id !== "string") return;
        var author = asObj(s.author_info);
        var track = makeTrack(
          s.item_id, cleanText(s.title), cleanText(author.name || author.nickname),
          cleanText(s.collection_name), cleanText(s.cover_url), num(s.duration, 0), "qs", qishuiQualityInfo(num(s.duration, 0))
        );
        if (track) items.push(track);
      });
      var next = cleanText(data.search_params);
      var more = data.has_more === true && !!next && items.length > 0;
      return {
        items: items,
        nextCursor: more ? ("qs|" + (pageNo + 1) + "|" + encodeURIComponent(next)) : null,
        totalEstimate: more ? (pageNo * limit + 1) : ((pageNo - 1) * limit + items.length)
      };
    });
  }

  // bili 仍需要官方动态签名，纯 JS 层不稳定：保留 provider 以显示平台名，搜索优雅返回空页。
  function searchBestEffort(source) {
    return function () {
      log.info("[qingmusic] " + source + " 平台搜索需官方动态签名，当前返回空结果");
      return Promise.resolve(emptyPage());
    };
  }
  var SEARCHERS = {
    kw: searchKuwo,
    kg: searchKugou,
    wy: searchNetease,
    tx: searchQQ,
    qs: searchQishui,
    bili: searchBestEffort("bili"),
    mg: searchMigu
  };
  function searchBySource(source, request) {
    var req = asObj(request);
    var keyword = cleanText(req.query);
    var limit = Math.min(num(req.limit, 20) || 20, 50);
    var cursor = qishuiCursor(req.cursor);
    if (!keyword) return Promise.resolve(emptyPage());
    if (source === AGGREGATE_PROVIDER_ID) {
      return Promise.all(PROVIDER_IDS.map(function (realSource) {
        return searchBySource(realSource, request).catch(function () { return emptyPage(); });
      })).then(function (pages) {
        var items = [], seen = {};
        pages.forEach(function (page) {
          (page.items || []).forEach(function (track) {
            var key = ((track.ref && track.ref.providerId) || "") + ":" + ((track.ref && track.ref.id) || track.title || "");
            if (!track || seen[key]) return;
            seen[key] = 1;
            items.push(track);
          });
        });
        return { items: items, nextCursor: null, totalEstimate: items.length };
      });
    }
    var fn = SEARCHERS[source] || searchBestEffort(source);
    var tStart = Date.now();
    return fn(keyword, cursor.pageNo, limit, cursor.token).catch(function (e) {
      log.error("[qingmusic] " + source + " search error: " + e);
      return emptyPage();
    }).then(function (p) {
      log.info("[qingmusic] SEARCH_TIMING source=" + source + " page=" + cursor.pageNo +
        " cost=" + (Date.now() - tStart) + "ms items=" + ((p && p.items || []).length) +
        " hasNext=" + (p && p.nextCursor ? "Y" : "N"));
      return p;
    });
  }

  // ============ 解析：青听网关 ============
  // 判断直链是否为需要本地解密的加密流（酷我 mflac / need_decrypt）。
  // 这类数据喂给普通播放器只会得到噪音（用户感知为「防盗广告」）。
  // 青听 App 用 final_ekey 本地解密，但 CeruMusic 播放器无此能力，须换成可播放的普通直链。
  function encryptedWithoutKey(d, url) {
    if (!d) return false;
    if (d.need_decrypt === true || d.needDecrypt === true) {
      return !(d.final_ekey || d.finalEkey);
    }
    var u = String(url || "").toLowerCase();
    if (u.indexOf("format$mflac") >= 0 || /\.mflac(?:[?#]|$)/.test(u)) {
      return !(d.final_ekey || d.finalEkey);
    }
    return false;
  }
  function headersOf(d) {
    var h = asObj(d && (d.playbackHeaders || d.headers));
    var out = {};
    Object.keys(h).forEach(function (k) {
      var v = h[k];
      if (v != null && String(v).trim()) out[k] = String(v);
    });
    return out;
  }
  // 网关只回 URL 不回档位；从 format/bitrate 参数反推 CeruMusic 实际档位，
  // 供播放界面显示“实际音质”。返回空表示无法判断，宿主回退到请求的档位。
  // 酷我实测：flac/2000=lossless(无损)，mp3/320=exhigh(超高)，mp3/128/aac=standard(标准)，
  // aac/48=hires(Hi-Res)，mflac=master(母带，加密)。
  function actualQualityFromUrl(url, declaredFormat) {
    var u = String(url || "");
    var fmt = cleanText(declaredFormat).toLowerCase();
    if (!fmt) fmt = ((u.match(/[?&]format\$([^&]+)/i) || [])[1] || "").toLowerCase();
    if (!fmt) {
      var ext = (u.split("?")[0].match(/\.([a-z0-9]+)$/i) || [])[1] || "";
      fmt = ext.toLowerCase();
    }
    var br = num((u.match(/[?&]bitrate\$([0-9]+)/i) || [])[1], 0);
    if (!fmt) return "";
    if (/mflac|flate|qmc/.test(fmt)) return "master";
    if (fmt === "flac") {
      if (br >= 3000) return "hires";
      return "flac";
    }
    if (fmt === "ape") return "flac";
    if (fmt === "mp3") return br >= 300 ? "320k" : "128k";
    if (fmt === "aac" || fmt === "m4a") {
      if (br >= 300) return "320k";
      // 酷我 aac/48 承载 Hi-Res；其余 aac（含 bitrate$1）按标准音质显示
      if (br === 48) return "hires";
      return "128k";
    }
    if (fmt === "wav") return "flac";
    return "";
  }
  function doResolve(source, rid, level, ticket) {
    var url = GW_BASE + "/music/resolve-url";
    var bodyStr = JSON.stringify({ source: source, rid: String(rid), level: level });
    // 新青听(v1.4.2)网关要求 resolve 也带完整客户端签名头（Ts/Nonce/Sign + 版本头），
    // 否则返回 APP_UPGRADE_REQUIRED/AUTH_CREDENTIALS_REJECTED；汽水还会因旧版本返回
    // QISHUI_CLIENT_UNSUPPORTED(503)。用 buildAuthHeaders 生成签名头 + Bearer ticket。
    var headers = buildAuthHeaders("POST", url, bodyStr, DEFAULT_DEVICE_ID);
    headers["Authorization"] = "Bearer " + ticket;
    headers["Content-Type"] = "application/json";
    headers["User-Agent"] = UA;
    return http.post(url, {
      headers: headers,
      body: bodyStr
    }).then(function (resp) {
      var data = asObj(resp);
      var d = data && data.data;
      if (!data || Number(data.code) !== 0 || !d || !d.url) {
        return failure((data && data.code) || "RESOLVE_FAILED", (data && data.message) || "播放地址解析失败", true);
      }
      // 汽水(qs) 直链是标准 ISO BMFF CENC 加密音频：网关同时返回 cek(16字节hex) 与
      // encryption="cenc"。旧版把这两个字段丢弃，宿主直接把加密流喂给播放器，
      // AAC 解码器全部解成静音（表现为“能播放但没声音”）。这里透传给宿主：
      // decryptKey=cek, decryptFormat="cenc"，由 CeruMusic 的 CENC 解密层按
      // senc 里的 sample IV 做 AES-128-CTR 解密。有密钥即视为可播放，不走降级。
      var cencKey = cleanText(d.cek || d.CEK);
      var cencEnc = cleanText(d.encryption || d.encrypt).toLowerCase();
      var isCenc = cencEnc === "cenc" && /^[0-9a-f]{32}$/i.test(cencKey);
      var noKeyEncrypted = encryptedWithoutKey(d, d.url) && !isCenc;
      // 网关返回毫秒过期时间优先，缺省退化为 1 小时。
      var exp = num(d.expiresAt, 0);
      if (exp > 0 && exp < 1000000000000) exp *= 1000;
      return {
        ok: true,
        url: String(d.url),
        requestHeaders: headersOf(d),
        decryptKey: isCenc ? cencKey : "",
        decryptFormat: isCenc ? "cenc" : cleanText(d.format || ""),
        encrypted: noKeyEncrypted,
        level: level,
        // 从 CDN 直链反推档位对汽水(qs)等平台不可靠：网关只回容器格式(m4a/mp4)、
        // 从不带 bitrate，导致 exhigh/hires 被误判成 128k(标准)、lossless 被判空。
        // 网关是「按请求 level 返回对应档位」的，降级时 resolvePlayable 也会把 level
        // 换成降级后的实际档位，所以直接用 level 映射才是真实档位。levelToValue 产出
        // 的是 CeruMusic 标准 value（128k/320k/flac/hires/master...），宿主可正确显示。
        // 认不出的原生 level 再回退 URL 反推（兼容酷我 resolver 等 format/bitrate 精确的场景）。
        actualQuality: levelToValue(level) || actualQualityFromUrl(d.url, d.format),
        expiresAt: exp || (Date.now() + 3600 * 1000),
        stream: false,
        raw: data
      };
    });
  }

  // 可播放档位降级顺序：从高到低，遇到「加密且无密钥」的档位自动换下一个。
  // 只在酷我系需要（mflac），其它平台原样返回。
  var PLAYABLE_FALLBACK = {
    jymaster: ["lossless", "exhigh", "standard"],
    hires: ["lossless", "exhigh", "standard"],
    flac32bit: ["lossless", "exhigh", "standard"],
    lossless: ["exhigh", "standard"],
    sky: ["lossless", "exhigh", "standard"],
    jyeffect: ["exhigh", "standard"]
  };
  function resolvePlayable(source, rid, level, ticket) {
    return doResolve(source, rid, level, ticket).then(function (res) {
      if (!res || !res.ok || !res.encrypted) return res;
      var chain = PLAYABLE_FALLBACK[level] || [];
      log.info("[qingmusic] " + source + " " + level + " 返回加密流且无密钥，降级换可播放档位");
      var i = 0;
      function next() {
        if (i >= chain.length) {
          return failure("ENCRYPTED_NO_KEY", "该音质为加密格式，CeruMusic 暂不支持播放", false);
        }
        var lv = chain[i++];
        return doResolve(source, rid, lv, ticket).then(function (r2) {
          if (r2 && r2.ok && !r2.encrypted) return r2;
          return next();
        });
      }
      return next();
    });
  }
  function resolveWithTicket(source, rid, level) {
    return getTicket(false).then(function (ticket) {
      return resolvePlayable(source, rid, level, ticket).then(function (res) {
        if (!res.ok) {
          var code = String(res.failure && res.failure.code || "");
          if (/ticket|401|403|expire|invalid/i.test(code)) {
            return getTicket(true).then(function (t2) { return resolvePlayable(source, rid, level, t2); });
          }
        }
        return res;
      });
    }).catch(function (e) {
      return failure("HTTP_ERROR", (e && e.message) || e, true);
    });
  }
  // 酷我母带等档位是 QMC v2 加密 mflac，网关 resolve-url 不给 ekey。
  // 青听自家走 http://175.27.166.236:8938/kwurl?id=&level=&mode=local 拿带 final_ekey 的响应，
  // 再由原生 so 解密。这里改为透传 ekey 给宿主，由 CeruMusic 的 QMC v2 流式解密器处理。
  var KW_RESOLVER = "http://175.27.166.236:8938/kwurl";
  function resolveKuwoResolver(rid, level, quality) {
    // kwurl 服务档位：master(加密母带)/hires/lossless/exhigh/standard
    var lvl = quality === "master" ? "master" : level;
    if (lvl === "jymaster") lvl = "master";
    var url = KW_RESOLVER + "?id=" + encodeURIComponent(rid) + "&level=" + encodeURIComponent(lvl) +
      "&type=json&mode=local";
    return http.get(url, { headers: { "User-Agent": UA, "Accept": "application/json" } }).then(function (resp) {
      var d = asObj(resp);
      var body = Number(d.code) === 200 ? asObj(d.data) : d;
      if (!body || !body.url) return failure("KW_RESOLVER_FAILED", (d && d.msg) || "酷我解析失败", true);
      var needDecrypt = body.need_decrypt === true || body.needDecrypt === true;
      var ekey = cleanText(body.final_ekey || body.finalEkey);
      return {
        ok: true,
        url: String(body.url),
        requestHeaders: headersOf(body),
        decryptKey: needDecrypt ? ekey : "",
        decryptFormat: cleanText(body.format || ""),
        actualQuality: actualQualityFromUrl(body.url, body.format),
        expiresAt: Date.now() + 3600 * 1000,
        stream: false,
        encrypted: needDecrypt && !ekey,
        raw: d
      };
    }).catch(function (e) {
      return failure("KW_RESOLVER_ERROR", (e && e.message) || e, true);
    });
  }
  function resolveBySource(source, ref, quality) {
    var r = asObj(ref), data = asObj(r.data);
    var rid = cleanText(data.rid) || cleanText(data.id) || cleanText(r.id);
    var level = gatewayLevel(source, quality);
    log.info("[qingmusic] resolve " + source + " rid=" + rid + " level=" + level);
    if (!rid) return Promise.resolve(failure("NO_RID", "缺少歌曲 ID", false));
    // 酷我：优先走带 ekey 的解析服务，让母带档可真正解密播放。
    if (source === "kw") {
      return resolveKuwoResolver(rid, level, String(quality || "").toLowerCase()).then(function (res) {
        // 服务不可用（带 ekey 的失败是可重试）时回退通用网关降级逻辑。
        if (res && res.ok) return res;
        var code = String((res && res.failure && res.failure.code) || "");
        log.info("[qingmusic] kw 解析服务失败(" + code + ")，回退网关");
        return resolveWithTicket(source, rid, level);
      });
    }
    return resolveWithTicket(source, rid, level);
  }

  // ============ 歌词：按平台原生 ID 精确查询，杜绝串台 ============
  var EMPTY_LYRICS = { lines: [], lrc: "", offsetMs: 0 };
  function lrcStamp(ms) {
    var total = Math.max(0, Math.floor(ms / 1000)), m = Math.floor(total / 60), s = total % 60;
    return "[" + (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s + ".00]";
  }
  // 通用 LRC 文本解析：支持 [mm:ss.xx] / [mm:ss:xx] 及一行多时间戳
  function parseLrcText(raw) {
    var text = String(raw == null ? "" : raw)
      .replace(/\r/g, "\n").replace(/\r\\n/g, "\n");
    var out = [];
    text.split("\n").forEach(function (line) {
      var m = line.match(/^\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\](.*)$/);
      if (!m) return;
      var mins = parseInt(m[1], 10), secs = parseInt(m[2], 10);
      var frac = m[3] || "0";
      while (frac.length < 3) frac += "0";
      var ms = Math.round(mins * 60000 + secs * 1000 + parseInt(frac.slice(0, 3), 10));
      var content = cleanText(m[4]);
      if (!content) return; // 跳过 [ti:] [ar:] [by:] [offset:] 等元信息
      out.push({ text: content, startTimeMs: ms });
    });
    out.sort(function (a, b) { return a.startTimeMs - b.startTimeMs; });
    return out;
  }
  function lrcResult(lines, rawLrc) {
    if (!lines || !lines.length) return EMPTY_LYRICS;
    var lrc = rawLrc && String(rawLrc).indexOf("[") >= 0
      ? String(rawLrc)
      : lines.map(function (l) { return lrcStamp(l.startTimeMs) + l.text; }).join("\n");
    return { lines: lines, lrc: lrc, offsetMs: 0 };
  }
  function base64DecodeUtf8(b64) {
    var s = String(b64 == null ? "" : b64).replace(/\s/g, "");
    if (!s) return "";
    var alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    var bytes = [], buf = 0, bits = 0;
    for (var i = 0; i < s.length; i++) {
      var idx = alphabet.indexOf(s.charAt(i));
      if (idx < 0) break;
      buf = (buf << 6) | idx; bits += 6;
      if (bits >= 8) { bits -= 8; bytes.push((buf >> bits) & 0xFF); }
    }
    if (!bytes.length) return "";
    // UTF-8 解码（避免依赖 atob/TextDecoder，兼容 V3 沙箱）
    var out = "", j = 0;
    try {
      while (j < bytes.length) {
        var c = bytes[j++];
        if (c < 0x80) { out += String.fromCharCode(c); }
        else if (c < 0xE0 && j < bytes.length) { out += String.fromCharCode(((c & 0x1F) << 6) | (bytes[j++] & 0x3F)); }
        else if (c < 0xF0 && j + 1 < bytes.length) { out += String.fromCharCode(((c & 0x0F) << 12) | ((bytes[j++] & 0x3F) << 6) | (bytes[j++] & 0x3F)); }
        else if (j + 2 < bytes.length) { out += String.fromCharCode(((c & 0x07) << 18) | ((bytes[j++] & 0x3F) << 12) | ((bytes[j++] & 0x3F) << 6) | (bytes[j++] & 0x3F)); }
      }
    } catch (e) { return ""; }
    return out;
  }
  // 校验歌词元信息里的歌名是否与目标匹配（防止接口返回错歌）
  function lrcTitleMatches(rawLrc, title) {
    var m = String(rawLrc || "").match(/\[ti:([^\]]*)\]/i);
    if (!m) return true; // 无 ti 标签时不擅自否定
    var got = cleanText(m[1]).toLowerCase(), want = cleanText(title).toLowerCase();
    if (!got || !want) return true;
    return got === want || got.indexOf(want) >= 0 || want.indexOf(got) >= 0;
  }
  // ---- 酷我：rid 即 musicId ----
  // 逐字歌词已下沉到 CeruMusic 宿主：KuwoLyricsClient 直连 newlyric.lrc，
  // 插件不再请求/回传 kwkrc；这里只提供 songinfoandlrc 逐行歌词兜底。
  // 若某插件 manifest 声明 wordLyrics 能力，可在此自行返回逐字歌词。
  function fetchKuwoLyrics(rid) {
    if (!rid) return Promise.resolve(EMPTY_LYRICS);
    var url = "http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=" + encodeURIComponent(rid);
    function attempt(n) {
      return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
        var data = asObj(resp);
        var list = (data.data && data.data.lrclist) || [];
        if (!Array.isArray(list)) list = [];
        var lines = [];
        list.forEach(function (item) {
          var text = cleanText(item.lineLyric || item.lrc || "");
          if (!text) return;
          lines.push({ text: text, startTimeMs: Math.round(num(item.time, 0) * 1000) });
        });
        if (lines.length) return lrcResult(lines);
        if (n < 2) return attempt(n + 1);
        return EMPTY_LYRICS;
      }).catch(function (e) {
        if (n < 2) return attempt(n + 1);
        log.error("[qingmusic] 酷我歌词失败: " + e);
        return EMPTY_LYRICS;
      });
    }
    return attempt(0);
  }
  // ---- 网易云：song id 精确 ----
  function fetchNeteaseLyrics(id, title) {
    if (!id) return Promise.resolve(EMPTY_LYRICS);
    var url = "https://music.163.com/api/song/lyric?id=" + encodeURIComponent(id) + "&lv=1&kv=1&tv=-1";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://music.163.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var lrcNode = data.lrc || {};
      var raw = lrcNode.lyric || "";
      if (!raw) return EMPTY_LYRICS;
      var lines = parseLrcText(raw);
      if (!lines.length) return EMPTY_LYRICS;
      return lrcResult(lines, raw);
    }).catch(function (e) { log.error("[qingmusic] 网易云歌词失败: " + e); return EMPTY_LYRICS; });
  }
  // ---- 网易云：按歌名+歌手搜索（qs/bili 等无原生歌词平台的兜底）----
  // 汽水搜索结果不返回可作歌词 key 的原生 ID，旧版走酷我歌名匹配但酷我对
  // “歌名+歌手”查询往往返回翻唱，匹配不到原版 -> 歌词全空。改用网易云：
  // 先 search 拿 song id（首个结果即原版），再复用 fetchNeteaseLyrics 取 LRC。
  function fetchNeteaseLyricsByQuery(title, artist) {
    var kw = cleanText(title);
    if (!kw) return Promise.resolve(EMPTY_LYRICS);
    var q = cleanText(artist) ? (kw + " " + cleanText(artist)) : kw;
    var searchUrl = "https://music.163.com/api/search/get?s=" + encodeURIComponent(q) +
      "&type=1&offset=0&limit=6";
    return http.get(searchUrl, { headers: { "User-Agent": UA, "Referer": "https://music.163.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var songs = (data.result && data.result.songs) || [];
      var want = cleanText(title).toLowerCase();
      var wantArtist = cleanText(artist).toLowerCase();
      var picked = null;
      // 优先：歌名精确 + 歌手匹配；其次：任一条歌名匹配。
      for (var i = 0; i < songs.length; i++) {
        var nm = cleanText(songs[i].name).toLowerCase();
        var ar = cleanText(songs[i].artists && songs[i].artists[0] && songs[i].artists[0].name).toLowerCase();
        var nameOk = nm === want || nm.indexOf(want) === 0;
        var artistOk = !wantArtist || ar.indexOf(wantArtist) >= 0 || wantArtist.indexOf(ar) >= 0;
        if (nameOk && artistOk) { picked = songs[i].id; break; }
      }
      if (!picked) {
        for (var j = 0; j < songs.length; j++) {
          if (cleanText(songs[j].name).toLowerCase().indexOf(want) >= 0) { picked = songs[j].id; break; }
        }
      }
      if (!picked) return EMPTY_LYRICS;
      return fetchNeteaseLyrics(picked, title);
    }).catch(function (e) { log.error("[qingmusic] 网易云歌词搜索失败: " + e); return EMPTY_LYRICS; });
  }
  // ---- QQ：songmid 精确 ----
  function fetchQQLyrics(mid, title) {
    if (!mid) return Promise.resolve(EMPTY_LYRICS);
    var url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" +
      encodeURIComponent(mid) + "&format=json&nobase64=1&g_tk=5381";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://y.qq.com/" } }).then(function (resp) {
      var data = asObj(resp);
      // 保留原始换行，不能用 cleanText（会压掉 \n 导致 LRC 解析失败）
      var raw = data && data.lyric != null ? String(data.lyric) : "";
      if (!raw) return EMPTY_LYRICS;
      var lines = parseLrcText(raw);
      if (!lines.length || !lrcTitleMatches(raw, title)) return EMPTY_LYRICS;
      return lrcResult(lines, raw);
    }).catch(function (e) { log.error("[qingmusic] QQ歌词失败: " + e); return EMPTY_LYRICS; });
  }
  // ---- 酷狗：按歌名(带歌手)搜候选，校验歌名/歌手匹配后取歌词 ----
  function fetchKugouLyrics(hash, title, artist) {
    var kw = cleanText(title);
    if (!kw) return Promise.resolve(EMPTY_LYRICS);
    // 去掉 (Live)/(演唱会)/- 歌手 等后缀，得到纯歌名再检索
    var want = kw.toLowerCase().replace(/[（(][^）)]*[）)]/g, "").replace(/[-—–].*$/, "")
      .replace(/\s*(live|现场|演唱会).*$/i, "").trim();
    if (!want) want = kw.toLowerCase();
    // 优先用歌曲 FileHash 精确查歌词候选（与青听一致）：同名歌曲有几十个版本，
    // 纯歌名搜索取首位会命中只有几行的残缺歌词。hash 查询首位天然对应当前歌曲。
    // hash 不可用时才回退纯歌名搜索，并按歌手/歌名校验。
    var useHash = !!hash;
    var url = useHash
      ? "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=&hash=" +
        encodeURIComponent(hash) + "&timelength=0"
      : "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=" +
        encodeURIComponent(want) + "&duration=300";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://www.kugou.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var list = data.candidates || [];
      if (!Array.isArray(list)) list = [];
      var picked = null;
      if (useHash) {
        // hash 精确查：首位候选即当前歌曲；仅在首位无 id/accesskey 时顺延。
        for (var h = 0; h < list.length; h++) {
          if (list[h].id && list[h].accesskey) { picked = list[h]; break; }
        }
      } else {
        // 歌名回退：去掉括号/Live 后缀后校验歌名，尽量带歌手校验。
        var wantArtist = cleanText(artist).toLowerCase();
        for (var i = 0; i < list.length; i++) {
          var c = list[i];
          var song = cleanText(c.song).toLowerCase().replace(/\s*\(.*?\)\s*/g, "");
          var singer = cleanText(c.singer).toLowerCase();
          var nameOk = song === want || song.indexOf(want) >= 0 || want.indexOf(song) >= 0;
          var artistOk = !wantArtist || singer.indexOf(wantArtist) >= 0 || wantArtist.indexOf(singer) >= 0;
          if (nameOk && artistOk && c.id && c.accesskey) { picked = c; break; }
        }
      }
      if (!picked) return EMPTY_LYRICS;
      // 同时取 KRC 原文（给 App 通用解码器解精确逐字）和 LRC（逐行兜底）。
      // 契约：rawLyrics{platform,format,data} —— App 按 platform 分派解码器，
      // 换音源插件只要报 kg 即可复用，插件本身不解密。
      var base = "https://lyrics.kugou.com/download?ver=1&client=pc&id=" +
        encodeURIComponent(picked.id) + "&accesskey=" + encodeURIComponent(picked.accesskey) +
        "&charset=utf8";
      var krcUrl = base + "&fmt=krc";
      var lrcUrl = base + "&fmt=lrc";
      return http.get(krcUrl, { headers: { "User-Agent": UA, "Referer": "https://www.kugou.com/" } }).then(function (rk) {
        var dk = asObj(rk);
        var krcData = cleanText(dk.content || "");
        // 回传原始 KRC 给 App 解码；LRC 另取一份作兜底
        return http.get(lrcUrl, { headers: { "User-Agent": UA, "Referer": "https://www.kugou.com/" } }).then(function (rl) {
          var dl = asObj(rl);
          var raw = base64DecodeUtf8(dl.content || "") || cleanText(dl.content || "");
          var lines = parseLrcText(raw);
          var result = lines.length ? lrcResult(lines, raw) : {
            lines: [], lrc: raw || "", offsetMs: 0
          };
          if (krcData) {
            result.rawLyrics = { platform: "kg", format: "krc", data: krcData };
          }
          return result;
        }).catch(function () {
          // LRC 兜底失败：仍把 KRC 回传，让 App 解码器处理
          return krcData ? { lines: [], lrc: "", offsetMs: 0, rawLyrics: { platform: "kg", format: "krc", data: krcData } } : EMPTY_LYRICS;
        });
      }).catch(function (e) {
        // KRC 失败时退回原 LRC 逻辑，保证老能力不丢
        return http.get(lrcUrl, { headers: { "User-Agent": UA, "Referer": "https://www.kugou.com/" } }).then(function (rl) {
          var dl = asObj(rl);
          var raw = base64DecodeUtf8(dl.content || "") || cleanText(dl.content || "");
          if (!raw) return EMPTY_LYRICS;
          return lrcResult(parseLrcText(raw), raw);
        }).catch(function (e2) { log.error("[qingmusic] 酷狗歌词失败: " + e2); return EMPTY_LYRICS; });
      });
    }).catch(function (e) { log.error("[qingmusic] 酷狗歌词失败: " + e); return EMPTY_LYRICS; });
  }
  // 酷我按歌名精确匹配（仅用于无原生 lyric 接口的 qs/bili 及旧缓存兜底，宁缺勿错）
  function fetchKuwoLyricsExact(title, artist) {
    var kw = cleanText(title);
    if (!kw) return Promise.resolve(EMPTY_LYRICS);
    var query = cleanText(artist) ? (kw + " " + cleanText(artist)) : kw;
    var url = "http://search.kuwo.cn/r.s?all=" + encodeURIComponent(query) +
      "&ft=music&itemset=web_2013&client=kt&pn=0&rn=10&rformat=json&encoding=utf8";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp);
      var list = data.abslist || [];
      if (!Array.isArray(list)) list = [list];
      var want = cleanText(title).toLowerCase();
      var wantArtist = cleanText(artist).toLowerCase();
      var picked = "";
      for (var i = 0; i < list.length; i++) {
        var rid = String(list[i].MUSICRID || list[i].rid || "").replace(/^MUSIC_/, "");
        var nm = cleanText(list[i].NAME || list[i].SONGNAME).toLowerCase();
        var ar = cleanText(list[i].ARTIST).toLowerCase();
        var nameOk = nm === want || (want.indexOf(nm) >= 0 && nm.length >= want.length - 4);
        var artistOk = !wantArtist || ar.indexOf(wantArtist) >= 0 || wantArtist.indexOf(ar) >= 0;
        if (rid && nameOk && artistOk) { picked = rid; break; }
      }
      if (!picked) return EMPTY_LYRICS;
      return fetchKuwoLyrics(picked);
    }).catch(function (e) { return EMPTY_LYRICS; });
  }
  // mg 小粉源：搜索结果直接带 lrcUrl，优先使用原生歌词，失败再走酷我精确兜底
  function fetchMiguLyrics(lrcUrl) {
    var url = cleanText(lrcUrl);
    if (!url) return Promise.resolve(EMPTY_LYRICS);
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://music.migu.cn/" } }).then(function (resp) {
      var raw = String(resp == null ? "" : resp);
      var wrapped = asObj(resp);
      // asObj 对纯 LRC 文本会返回 {}，只有确实解析出对象字段时才解包，避免把正文清空
      if (wrapped && typeof wrapped === "object" && !Array.isArray(wrapped) && Object.keys(wrapped).length) {
        raw = cleanText(wrapped.content || wrapped.lyric || wrapped.lrc || wrapped.data || "");
      }
      if (!raw || raw.indexOf("[") < 0) return EMPTY_LYRICS;
      return lrcResult(parseLrcText(raw), raw);
    }).catch(function () { return EMPTY_LYRICS; });
  }
  function lyricsBySource(source, ref) {
    var r = asObj(ref), data = asObj(r.data);
    var rid = cleanText(data.rid) || cleanText(r.id);
    var title = cleanText(data.title) || cleanText(data.name) || cleanText(r.title);
    var artist = cleanText(data.artist) || cleanText(data.singer) || cleanText(r.artist);
    if (source === "wy") return fetchNeteaseLyrics(rid, title);
    if (source === "tx") return fetchQQLyrics(rid, title);
    if (source === "kg") return fetchKugouLyrics(rid, title, artist);
    if (source === "kw") return fetchKuwoLyrics(rid);
    if (source === "mg") {
      var lrcUrl = cleanText(data.lrcUrl);
      if (lrcUrl) return fetchMiguLyrics(lrcUrl);
    }
    // qs / bili 及无原生歌词直链的旧缓存：优先网易云按歌名+歌手搜索（命中率高），
    // 失败再退回酷我歌名精确匹配。两者都不匹配才返回空。
    return fetchNeteaseLyricsByQuery(title, artist).then(function (res) {
      if (res && res.lines && res.lines.length) return res;
      return fetchKuwoLyricsExact(title, artist);
    });
  }

  // ============ 评论：青听 pinglun ============
  function fetchComments(input) {
    var raw = asObj(input);
    var rid = String(raw.id || (raw.song && raw.song.songmid) || "").trim();
    var source = String(raw.source || "kw");
    var platform = PROVIDER_IDS.indexOf(source) >= 0 ? source : "kw";
    var page = num(raw.page, 1) || 1;
    if (!rid) return Promise.resolve({ comments: [], total: 0, page: page, maxPage: 1 });
    var url = "https://music.haitangw.cc/pinglun/" + encodeURIComponent(platform) + "pl.php?songmid=" + encodeURIComponent(rid);
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp);
      var list = (data.data && data.data.comments) || data.comments || [];
      if (!Array.isArray(list)) list = [];
      var comments = list.map(function (c) {
        return {
          id: String(c.id || ""),
          text: cleanText(c.text),
          userName: cleanText(c.userName || c.nickname || c.uname),
          avatar: httpsUrl(c.avatar || c.uPic || ""),
          likedCount: num(c.likedCount, 0),
          timeStr: cleanText(c.timeStr || c.time || ""),
          location: cleanText(c.location || ""),
          reply: Array.isArray(c.reply) ? c.reply : []
        };
      }).filter(function (c) { return c.text; });
      return { comments: comments, total: comments.length, page: page, maxPage: 1 };
    }).catch(function (e) {
      log.error("[qingmusic] 评论失败: " + e);
      return { comments: [], total: 0, page: page, maxPage: 1 };
    });
  }

  // ============ 排行榜：按平台分派（宿主会为每个 source 调用 rank.boards / rank.list） ============
  var FALLBACK_BOARDS = [
    { id: "16", name: "酷我热歌榜" }, { id: "93", name: "酷我飙升榜" },
    { id: "17", name: "酷我新歌榜" }, { id: "26", name: "经典怀旧榜" },
    { id: "28", name: "网络歌曲榜" }, { id: "5", name: "内地榜" },
    { id: "104", name: "酷我华语榜" }, { id: "182", name: "酷我粤语榜" }
  ];
  var KG_FALLBACK_BOARDS = [
    { id: "8888", name: "TOP500" }, { id: "6666", name: "飙升榜" },
    { id: "23784", name: "网络榜" }, { id: "21101", name: "分享榜" },
    { id: "33164", name: "纯音乐榜" }, { id: "33161", name: "古风榜" },
    { id: "33165", name: "粤语榜" }, { id: "33166", name: "欧美榜" },
    { id: "33160", name: "电音榜" }, { id: "24971", name: "DJ热歌榜" },
    { id: "31308", name: "华语新歌榜" }
  ];
  var TX_FALLBACK_BOARDS = [
    { id: "4", name: "流行指数榜" }, { id: "26", name: "热歌榜" },
    { id: "27", name: "新歌榜" }, { id: "62", name: "飙升榜" },
    { id: "28", name: "网络歌曲榜" }, { id: "5", name: "内地榜" },
    { id: "3", name: "欧美榜" }, { id: "59", name: "香港地区榜" },
    { id: "16", name: "韩国榜" }, { id: "17", name: "日本榜" },
    { id: "60", name: "抖快榜" }, { id: "29", name: "影视金曲榜" }
  ];
  var MG_BOARDS = [
    { id: "27553319", name: "新歌榜" }, { id: "27186466", name: "热歌榜" },
    { id: "27553408", name: "原创榜" }, { id: "75959118", name: "音乐风向榜" },
    { id: "76557036", name: "彩铃分贝榜" }, { id: "76557745", name: "会员臻爱榜" },
    { id: "23189800", name: "港台榜" }, { id: "23189399", name: "内地榜" },
    { id: "19190036", name: "欧美榜" }, { id: "83176390", name: "国风金曲榜" }
  ];
  var QS_BOARDS = [
    { id: "7036274230471712007", name: "热歌榜" },
    { id: "7060812597884869927", name: "新歌榜" },
    { id: "7061475546400005410", name: "欧美榜" },
    { id: "7415959718721494311", name: "音乐人歌曲榜" }
  ];
  var BILI_BOARDS = [
    { id: "0", name: "全站排行榜" },
    { id: "3", name: "音乐榜" },
    { id: "1", name: "动画榜" },
    { id: "36", name: "知识榜" }
  ];
  var QISHUI_PC_PARAMS = {
    aid: "386088", app_name: "luna_pc", region: "cn", geo_region: "cn", os_region: "cn",
    sim_region: "", device_id: "2081836196178571", cdid: "", iid: "2081836196182667",
    version_name: "3.8.0", version_code: "30080000", channel: "official", build_mode: "master",
    network_carrier: "", ac: "wifi", tz_name: "Asia/Shanghai", resolution: "",
    device_platform: "windows", device_type: "Windows", os_version: "Windows 11 Pro for Workstations",
    fp: "2081836196178571"
  };
  function rankSource(raw) {
    var s = cleanText(raw && (raw.source || raw.providerId));
    if (s === AGGREGATE_PROVIDER_ID) return AGGREGATE_PROVIDER_ID;
    return PROVIDER_IDS.indexOf(s) >= 0 ? s : "kw";
  }
  function sourceFromBoardId(value, fallback) {
    var m = String(value || "").trim().match(/^(kw|kg|wy|tx|qs|bili|mg)__/);
    return m ? m[1] : (fallback || "kw");
  }
  function rankBoardId(value, source) {
    var id = String(value || "").trim();
    // 聚合榜的 id 形如 kg__8888，按前缀还原真实平台与榜单 id。
    var m = id.match(/^(kw|kg|wy|tx|qs|bili|mg)__(.+)$/);
    if (m) return m[2];
    var prefix = source + "__";
    if (id.indexOf(prefix) === 0) id = id.slice(prefix.length);
    return id;
  }
  function rankBoard(source, id, name, pic, description) {
    var cleanId = rankBoardId(id, source);
    if (!cleanId) return null;
    return {
      id: cleanId, bangid: cleanId, name: cleanText(name) || cleanId,
      description: cleanText(description).slice(0, 40),
      pic: httpsUrl(cleanText(pic || "").replace(/\{size\}/g, "300")),
      source: source, origin: source
    };
  }
  function boardPage(list, fallback) {
    var out = (list || []).filter(Boolean);
    return { list: out.length ? out : (fallback || []) };
  }

  function fetchKuwoBoards() {
    var url = "https://wapi.kuwo.cn/api/www/bang/bang/bangMenu";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp), out = [], seen = {};
      var groups = (data.data && data.data) || [];
      if (!Array.isArray(groups)) groups = [];
      groups.forEach(function (g) {
        var list = g.list || [];
        if (!Array.isArray(list)) return;
        list.forEach(function (b) {
          var id = String(b.sourceid || b.id || b.bangid || "");
          if (!id || seen[id]) return;
          seen[id] = 1;
          out.push(rankBoard("kw", id, b.name, b.img || b.pic, b.intro));
        });
      });
      return boardPage(out, FALLBACK_BOARDS);
    }).catch(function () { return { list: FALLBACK_BOARDS }; });
  }

  function fetchKugouBoards() {
    var url = "http://mobilecdnbj.kugou.com/api/v5/rank/list?version=9108&plat=0&showtype=2&parentid=0&apiver=6&area_code=1&withsong=1";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp), rows = (data.data && data.data.info) || [];
      if (!Array.isArray(rows)) rows = [];
      var out = [], seen = {};
      rows.forEach(function (b) {
        if (num(b.isvol, 0) !== 1) return;
        var id = String(b.rankid || "");
        if (!id || seen[id]) return;
        seen[id] = 1;
        out.push(rankBoard("kg", id, b.rankname, b.imgurl || b.banner_9, b.update_frequency));
      });
      return boardPage(out, KG_FALLBACK_BOARDS);
    }).catch(function () { return { list: KG_FALLBACK_BOARDS }; });
  }

  function fetchNeteaseBoards() {
    var url = "https://music.163.com/api/toplist";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://music.163.com/" } }).then(function (resp) {
      var data = asObj(resp), rows = data.list || [];
      if (!Array.isArray(rows)) rows = [];
      var out = [], seen = {};
      rows.forEach(function (b) {
        var id = String(b.id || "");
        if (!id || seen[id]) return;
        seen[id] = 1;
        out.push(rankBoard("wy", id, b.name, b.coverImgUrl || b.picUrl, b.updateFrequency));
      });
      return boardPage(out, [
        rankBoard("wy", "19723756", "飙升榜"),
        rankBoard("wy", "3779629", "新歌榜"),
        rankBoard("wy", "2884035", "原创榜")
      ]);
    }).catch(function () {
      return { list: [rankBoard("wy", "19723756", "飙升榜"), rankBoard("wy", "3779629", "新歌榜")] };
    });
  }

  function fetchQQBoards() {
    var url = "https://c.y.qq.com/v8/fcg-bin/fcg_myqq_toplist.fcg?g_tk=1928093487&inCharset=utf-8&outCharset=utf-8&notice=0&format=json&uin=0&needNewCode=1&platform=h5";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://y.qq.com/" } }).then(function (resp) {
      var data = asObj(resp), rows = (data.data && data.data.topList) || [];
      if (!Array.isArray(rows)) rows = [];
      var out = [], seen = {};
      rows.forEach(function (b) {
        var id = String(b.id || "");
        if (!id || id === "201" || seen[id]) return;
        seen[id] = 1;
        var name = cleanText(b.topTitle).replace(/^巅峰榜·/, "");
        if (name && name.slice(-1) !== "榜") name += "榜";
        out.push(rankBoard("tx", id, name, b.picUrl, ""));
      });
      return boardPage(out, TX_FALLBACK_BOARDS);
    }).catch(function () { return { list: TX_FALLBACK_BOARDS }; });
  }

  function fetchBoardsForSource(source) {
    if (source === "kg") return fetchKugouBoards();
    if (source === "wy") return fetchNeteaseBoards();
    if (source === "tx") return fetchQQBoards();
    if (source === "mg") return Promise.resolve(boardPage(MG_BOARDS.map(function (b) {
      return rankBoard("mg", b.id, b.name, "", "");
    })));
    if (source === "qs") return Promise.resolve(boardPage(QS_BOARDS.map(function (b) {
      return rankBoard("qs", b.id, b.name, "", "");
    })));
    if (source === "bili") return Promise.resolve(boardPage(BILI_BOARDS.map(function (b) {
      return rankBoard("bili", b.id, b.name, "", "");
    })));
    return fetchKuwoBoards();
  }
  function fetchAggregateBoards() {
    var sources = PROVIDER_IDS.slice();
    return Promise.all(sources.map(function (source) {
      return fetchBoardsForSource(source).catch(function () { return { list: [] }; });
    })).then(function (groups) {
      var out = [];
      // 每个平台取前 4 个榜单交错合并，避免聚合页被单一平台占满。
      for (var i = 0; i < 4; i++) {
        groups.forEach(function (group, index) {
          var board = group && group.list && group.list[i];
          if (!board) return;
          out.push({
            id: sources[index] + "__" + board.id,
            bangid: sources[index] + "__" + board.id,
            name: board.name,
            description: board.description,
            pic: board.pic,
            source: sources[index],
            origin: sources[index]
          });
        });
      }
      return { list: out };
    });
  }
  function fetchBoards(input) {
    var source = rankSource(input);
    if (source === AGGREGATE_PROVIDER_ID) return fetchAggregateBoards();
    return fetchBoardsForSource(source);
  }

  function kuwoRankSongs(boardId, page) {
    var url = "https://wapi.kuwo.cn/api/www/bang/bang/musicList?bangId=" + encodeURIComponent(boardId) +
      "&pn=" + page + "&rn=30";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp);
      var list = (data.data && data.data.musicList) || [];
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (s) {
        var t = makeTrack(s.rid || s.musicrid, s.name, s.artist, s.album, s.pic, s.duration, "kw");
        if (t) items.push(t);
      });
      return { items: items, nextCursor: items.length >= 30 ? String(page + 1) : null, totalEstimate: num(data.data && data.data.num, items.length) };
    }).catch(function (e) {
      log.error("[qingmusic] 酷我榜单失败: " + e);
      return emptyPage();
    });
  }

  function fillKugouRankArtworks(items) {
    var albumIds = {};
    items.forEach(function (t) {
      var aid = cleanText(t._albumId);
      if (aid && aid !== "0") albumIds[aid] = true;
    });
    var aids = Object.keys(albumIds);
    if (!aids.length) return Promise.resolve(items);
    return Promise.all(aids.map(function (aid) {
      return http.get("http://mobilecdn.kugou.com/api/v3/album/info?albumid=" + encodeURIComponent(aid),
        { headers: { "User-Agent": UA } }).then(function (r) {
          return { id: aid, url: cleanText((asObj(r).data || {}).imgurl) };
        }).catch(function () { return { id: aid, url: "" }; });
    })).then(function (covers) {
      var map = {};
      covers.forEach(function (c) { if (c.url) map[c.id] = c.url.replace(/\{size\}/g, "300"); });
      items.forEach(function (t) {
        var cover = map[t._albumId];
        if (cover && t.metadata) t.metadata.artworkUrl = httpsUrl(cover);
        delete t._albumId;
      });
      return items;
    });
  }

  function kugouRankSongs(boardId, page) {
    var pageSize = 30;
    var url = "http://mobilecdnbj.kugou.com/api/v3/rank/song?version=9108&ranktype=1&plat=0&pagesize=" +
      pageSize + "&area_code=1&page=" + page + "&rankid=" + encodeURIComponent(boardId) +
      "&with_res_tag=0&show_portrait_mv=1";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp);
      var list = (data.data && data.data.info) || [];
      if (!Array.isArray(list)) list = [];
      var items = [], seen = {};
      list.forEach(function (s) {
        var hash = cleanText(s.hash || s.sqhash || s["320hash"]);
        if (!hash || seen[hash]) return;
        seen[hash] = 1;
        var parts = splitKugouFilename(s.filename || s.songname);
        var authors = Array.isArray(s.authors) ? s.authors.map(function (a) { return cleanText(a.author_name); }).filter(Boolean).join("、") : "";
        var t = makeTrack(hash, cleanText(s.songname || parts.title), authors || parts.artist,
          cleanText(s.album_name), "", s.duration, "kg");
        if (t) { t._albumId = cleanText(s.album_id); items.push(t); }
      });
      return fillKugouRankArtworks(items).then(function (rows) {
        return {
          items: rows,
          nextCursor: rows.length >= pageSize ? String(page + 1) : null,
          totalEstimate: num(data.data && data.data.total, rows.length)
        };
      });
    }).catch(function (e) {
      log.error("[qingmusic] 酷狗榜单失败: " + e);
      return emptyPage();
    });
  }

  function neteaseRankSongs(boardId, page) {
    var url = "https://music.163.com/api/v6/playlist/detail?s=0&id=" + encodeURIComponent(boardId) +
      "&n=100&t=0";
    return http.get(url, { headers: {
      "User-Agent": UA,
      "Referer": "https://music.163.com/",
      "Cookie": NETEASE_PLAYLIST_COOKIE,
      "X-FORWARDED-FOR": "123.125.71.1",
      "CLIENT-IP": "123.125.71.1"
    } }).then(function (resp) {
      var data = asObj(resp), p = data.playlist || {};
      var list = p.tracks || [];
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (t) {
        var artists = (t.ar || t.artists || []).map(function (a) { return cleanText(a && a.name); }).filter(Boolean).join("、");
        var al = t.al || t.album || {};
        var item = makeTrack(t.id, t.name, artists, al.name, cleanText(al.picUrl || al.pic || ""),
          num(t.dt, 0) / 1000, "wy");
        if (item) items.push(item);
      });
      var pageSize = 100, start = (page - 1) * pageSize;
      var rows = items.slice(start, start + pageSize);
      if (page > 1 && !rows.length) return emptyPage();
      return { items: rows, nextCursor: start + rows.length < items.length ? String(page + 1) : null, totalEstimate: num(p.trackCount, items.length) };
    }).catch(function (e) {
      log.error("[qingmusic] 网易榜单失败: " + e);
      return emptyPage();
    });
  }

  function qqRankSongs(boardId, page) {
    if (page > 1) return Promise.resolve(emptyPage());
    var payload = JSON.stringify({
      toplist: {
        module: "musicToplist.ToplistInfoServer",
        method: "GetDetail",
        param: { topid: num(boardId, 0), num: 100, period: "" }
      },
      comm: { uin: 0, format: "json", ct: 20, cv: 1859 }
    });
    var url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&data=" +
      encodeURIComponent(payload);
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://y.qq.com/" } }).then(function (resp) {
      var data = asObj(resp);
      var list = (((data.toplist || {}).data || {}).songInfoList) || [];
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (s) {
        var singers = (s.singer || []).map(function (a) { return cleanText(a && a.name); }).filter(Boolean).join("、");
        var album = s.album || {};
        var pic = cleanText(album.mid) ? ("https://y.qq.com/music/photo_new/T002R300x300M000" + album.mid + ".jpg") : "";
        var t = makeTrack(s.mid || s.songmid, s.title || s.name, singers, album.name, pic, s.interval, "tx");
        if (t) items.push(t);
      });
      return { items: items, nextCursor: null, totalEstimate: num(list.length, items.length) };
    }).catch(function (e) {
      log.error("[qingmusic] QQ榜单失败: " + e);
      return emptyPage();
    });
  }

  function miguRankSongs(boardId, page) {
    if (page > 1) return Promise.resolve(emptyPage());
    var url = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/querycontentbyId.do?columnId=" +
      encodeURIComponent(boardId) + "&needAll=0";
    return http.get(url, { headers: { "User-Agent": MIGU_UA, "channel": "0146921" } }).then(function (resp) {
      var data = asObj(resp), column = data.columnInfo || {};
      var list = column.contents || [];
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (row) {
        var s = asObj(row.objectInfo || row);
        var imgs = Array.isArray(s.albumImgs) ? s.albumImgs.map(function (im) {
          return cleanText(im && (im.img || im.webpImg));
        }).filter(Boolean) : [];
        var artwork = miguArtwork(s) || (imgs.length ? httpsUrl(imgs[imgs.length - 1]) : "");
        var t = makeTrack(s.songId, s.songName, cleanText(s.singer), cleanText(s.album),
          artwork, miguDurationSec(s.duration), "mg", miguQualityInfo(s));
        if (t) {
          t.ref.data.copyrightId = cleanText(s.copyrightId);
          t.ref.data.contentId = cleanText(s.contentId);
          items.push(t);
        }
      });
      return { items: items, nextCursor: null, totalEstimate: num(list.length, items.length) };
    }).catch(function (e) {
      log.error("[qingmusic] 咪咕榜单失败: " + e);
      return emptyPage();
    });
  }

  function qishuiCover(value) {
    var v = asObj(value);
    if (v.uri && v.template_prefix) {
      return "https://p3-luna.douyinpic.com/img/" + v.uri + "~" + v.template_prefix + "-resize:960:960.png";
    }
    var urls = Array.isArray(v.urls) ? v.urls : [];
    if (!urls.length) return "";
    var first = String(urls[0]);
    if (!v.uri && /\/$/.test(first)) return "";
    return !v.uri || first.indexOf(v.uri) >= 0 ? first : first + v.uri;
  }
  function qishuiRankSongs(boardId, page) {
    var params = [];
    Object.keys(QISHUI_PC_PARAMS).forEach(function (k) {
      params.push(encodeURIComponent(k) + "=" + encodeURIComponent(QISHUI_PC_PARAMS[k]));
    });
    var url = "https://api.qishui.com/luna/pc/charts/" + encodeURIComponent(boardId) + "?" + params.join("&");
    return http.get(url, { headers: {
      "User-Agent": "LunaPC/3.8.0(467160162)",
      "Content-Type": "application/json; charset=utf-8",
      "x-luna-background-type": "foreground",
      "x-luna-is-background-req": "0",
      "x-luna-is-local-user": "1"
    } }).then(function (resp) {
      var data = asObj(resp), chart = data.chart || {};
      var list = Array.isArray(chart.track_ranks) ? chart.track_ranks : [];
      var items = [];
      list.forEach(function (row) {
        var s = asObj(row.track || row);
        var artists = Array.isArray(s.artists) ? s.artists : (s.author_info ? [s.author_info] : []);
        var artist = artists.map(function (a) {
          var user = asObj(a.user_info || a.author_info || a);
          return cleanText(user.name || user.nickname);
        }).filter(Boolean).join("、") || cleanText(s.artistName || s.author);
        var album = asObj(s.album);
        var pic = qishuiCover(album.url_cover) || qishuiCover(s.cover_url) || cleanText(s.image_url);
        var rawDuration = Number(s.duration || s.duration_ms) || 0;
        var duration = rawDuration > 10000 ? Math.floor(rawDuration / 1000) : rawDuration;
        var t = makeTrack(s.id || s.video_id || s.ugc_video_id, s.name || s.title || s.videoName,
          artist, album.name, pic, duration, "qs", qishuiQualityInfo(duration));
        if (t) items.push(t);
      });
      var pageSize = 20, start = (page - 1) * pageSize;
      var rows = items.slice(start, start + pageSize);
      if (page > 1 && !rows.length) return emptyPage();
      return { items: rows, nextCursor: start + rows.length < items.length ? String(page + 1) : null, totalEstimate: num(items.length, 0) };
    }).catch(function (e) {
      log.error("[qingmusic] 汽水榜单失败: " + e);
      return emptyPage();
    });
  }

  function biliRankSongs(boardId, page) {
    var url = "https://api.bilibili.com/x/web-interface/ranking/v2?rid=" + encodeURIComponent(boardId) + "&type=all";
    return http.get(url, { headers: { "User-Agent": UA, "Referer": "https://www.bilibili.com/" } }).then(function (resp) {
      var data = asObj(resp);
      if (num(data.code, 0) !== 0) throw new Error("B站榜单返回 " + data.code);
      var list = ((data.data || {}).list) || [];
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (s) {
        var owner = asObj(s.owner);
        var id = cleanText(s.bvid || s.aid);
        var t = makeTrack(id, cleanText(s.title), cleanText(owner.name), "",
          cleanText(s.pic), num(s.duration, 0), "bili", {});
        if (t) items.push(t);
      });
      var start = (page - 1) * 30;
      var rows = items.slice(start, start + 30);
      if (page > 1 && !rows.length) return emptyPage();
      return { items: rows, nextCursor: start + rows.length < items.length ? String(page + 1) : null, totalEstimate: items.length };
    }).catch(function (e) {
      log.error("[qingmusic] B站榜单失败: " + e);
      return emptyPage();
    });
  }

  function fetchRankList(input) {
    var raw = asObj(input);
    var source = rankSource(raw);
    var rawBoardId = raw.id || raw.bangid || "";
    // 聚合榜 id 带真实平台前缀，rank.list 由宿主传 source=mix，这里还原实际平台。
    if (source === AGGREGATE_PROVIDER_ID) source = sourceFromBoardId(rawBoardId, "kw");
    var boardId = rankBoardId(rawBoardId, source);
    var page = num(raw.page, 1) || 1;
    if (!boardId) return Promise.resolve(emptyPage());
    if (source === "kg") return kugouRankSongs(boardId, page);
    if (source === "wy") return neteaseRankSongs(boardId, page);
    if (source === "tx") return qqRankSongs(boardId, page);
    if (source === "mg") return miguRankSongs(boardId, page);
    if (source === "qs") return qishuiRankSongs(boardId, page);
    if (source === "bili") return biliRankSongs(boardId, page);
    return kuwoRankSongs(boardId, page);
  }

  // ============ 歌单广场：青听 gedan ============
  function playlistItem(p, source) {
    var id = String(p.rid || p.id || "").trim();
    if (!id) return null;
    source = source || "kw";
    return {
      ref: { providerId: source, kind: "playlist", id: id, data: { source: source, id: id } },
      title: cleanText(p.name || p.title),
      subtitle: cleanText(p.uname || p.userName || ""),
      playlist: {
        artworkUrl: httpsUrl(p.pic || p.img || ""),
        trackCount: String(p.total || p.trackCount || ""),
        description: cleanText(p.desc || p.digest || ""),
        author: cleanText(p.uname || p.userName || "")
      },
      extensions: { "linglan.origin": source, "linglan.originName": source.toUpperCase() }
    };
  }
  function playlistSource(raw) {
    var s = cleanText(raw && (raw.source || raw.providerId));
    return PROVIDER_IDS.indexOf(s) >= 0 ? s : "kw";
  }
  function normalizePlaylistItem(p, source) {
    if (!p) return null;
    return playlistItem({
      rid: p.rid || p.id || p.specialid || p.global_specialid,
      name: p.name || p.specialname,
      pic: p.pic || p.img,
      uname: p.uname || p.userName || p.author || p.nickname,
      total: p.total != null ? p.total : (p.song_count != null ? p.song_count : p.songcount),
      desc: p.desc || p.digest || p.intro
    }, source);
  }
  function fetchPlaylists(input) {
    var raw = asObj(input);
    var source = playlistSource(raw);
    var page = num(raw.page, 1) || 1;
    var limit = Math.min(num(raw.limit, 30) || 30, 60);
    // tagId 实际是青听标签的 id：酷我/酷狗/QQ 是数字，网易是分类中文名。
    var tag = cleanText(raw.query || raw.tagId || (raw.tags && raw.tags[0]) || "");
    if (!tag || tag === "hot" || tag === "全部") tag = "";
    // 汽水/哔哩/咪咕暂无公开歌单广场接口，留空不混用别家数据。
    if (source === "qs" || source === "bili" || source === "mg") {
      return Promise.resolve(emptyPage());
    }
    var url, pickList, headers = { "User-Agent": UA };
    if (source === "tx") {
      // QQ 官方广场：get_playlist_by_tag 必须带 module，否则报 500003。
      // tag 是数字分类 id（10000000=推荐），兼容旧中文名映射。
      var tid = /^\d+$/.test(tag) ? tag : (QQ_PLAZA_TAGS[tag] || "10000000");
      var payload = JSON.stringify({
        comm: { cv: 1602, ct: 20 },
        playlist: {
          method: "get_playlist_by_tag",
          param: { id: num(tid, 10000000), sin: 0, size: limit, order: 5, cur_page: page },
          module: "playlist.PlayListPlazaServer"
        }
      });
      url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&data=" +
        encodeURIComponent(payload);
      headers["Referer"] = "https://y.qq.com/";
      pickList = function (data) { return ((data.playlist || {}).data || {}).v_playlist || []; };
    } else if (source === "wy") {
      var cat = tag || WY_PLAZA_CATEGORS[tag] || "华语";
      url = "https://music.haitangw.cc/music/gedan/wy.php?type=getCategoryList&cat=" +
        encodeURIComponent(cat) + "&page=" + page + "&limit=" + limit + "&order=hot";
      pickList = function (data) { return (data.data && data.data.data) || []; };
    } else if (source === "kg") {
      // 酷狗 getSpecial：t 参数既要分类名也接受青听标签 id（5/6/7/3/8）
      var kgT = tag || "5";
      url = "http://www2.kugou.kugou.com/yueku/v9/special/getSpecial?is_ajax=1&cdn=cdn&t=" +
        encodeURIComponent(kgT) + "&c=&p=" + page;
      pickList = function (data) { return data.special_db || []; };
    } else {
      // 酷我：青听原版用 type=getTagLists&id=<数字标签id>；无 id 时取首页精选
      if (tag) {
        url = "https://music.haitangw.cc/music/gedan/kw.php?type=getTagLists&id=" +
          encodeURIComponent(tag) + "&page=" + page + "&limit=" + limit + "&order=hot";
      } else {
        url = "https://music.haitangw.cc/music/gedan/kw.php?name=%E7%B2%BE%E9%80%89&page=" +
          page + "&limit=" + limit;
      }
      pickList = function (data) { return (data.data && (data.data.musicList || data.data.data)) || []; };
    }
    return http.get(url, { headers: headers }).then(function (resp) {
      var data = asObj(resp);
      var list = pickList(data);
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (p) {
        var item;
        if (source === "tx") {
          item = playlistItem({
            rid: p.tid || p.dissid,
            name: p.title,
            pic: p.cover_url_medium || p.cover_url_big || p.cover_url_small,
            uname: ((p.creator_info || {}).nick) || "",
            total: (p.song_ids || []).length,
            desc: p.desc || ""
          }, source);
        } else {
          item = normalizePlaylistItem(p, source);
        }
        if (item) items.push(item);
      });
      return {
        items: items,
        nextCursor: items.length >= limit ? String(page + 1) : null,
        totalEstimate: num(data.total, num((data.data && data.data.total),
          num(((data.playlist || {}).data || {}).total, items.length)))
      };
    }).catch(function (e) {
      log.error("[qingmusic] 歌单列表失败 source=" + source + ": " + e);
      return emptyPage();
    });
  }
  // 各平台歌单广场分类：id → 请求用的分类值（QQ 用数字 id，其余用分类名）
  var QQ_PLAZA_TAGS = { "精选": "10000000", "全部": "10000000", "热门": "10000000" };
  var WY_PLAZA_CATEGORS = { "精选": "全部", "全部": "全部", "hot": "全部" };
  // 网易歌单详情游客 Cookie（取自青听 bundle，长期有效）
  var NETEASE_PLAYLIST_COOKIE = "MUSIC_U=0007A978925988D5B41C4380BDB8E91BD23886F476867BD39EE7B653E5AB8D53878F75577D3D2D30CFD7F016C07B332F84C15E1AF67FAE750CAAFC6A9A26CBF575AD7790F08BC96B4B9291DE806051F18A4A9A332C9946AE6913E1216BCE7B3FACA1F88B37F08179530F10EA77E3FB92F153C6E9547B6F5F81905CA3CCC050C600BC2F2E25B7578341AA96B2447B8E92E2EEB13E3CC7C879ACC0A2449787AF;os=pc;appver=8.9.70;";
  // 酷狗歌单歌曲只给 filename = "歌手 - 歌名"
  function splitKugouFilename(filename) {
    var s = cleanText(filename);
    var i = s.indexOf(" - ");
    if (i > 0) return { artist: s.slice(0, i).trim(), title: s.slice(i + 3).trim() };
    return { artist: "", title: s };
  }
  function fetchPlaylistDetail(input) {
    var raw = asObj(input);
    var source = playlistSource(raw);
    var id = String(raw.id || "").trim();
    var page = num(raw.page, 1) || 1;
    var limit = Math.min(num(raw.limit, 100) || 100, 200);
    if (!id) return Promise.resolve(null);
    // 汽水/哔哩/咪咕暂无公开歌单详情接口，不混用酷我数据
    if (source === "qs" || source === "bili" || source === "mg") return Promise.resolve(null);

    // ---- 小云：网易官方歌单详情 ----
    if (source === "wy") {
      var wyUrl = "https://music.163.com/api/v6/playlist/detail?s=0&id=" + encodeURIComponent(id) +
        "&n=" + Math.max(limit, 100) + "&t=0";
      return http.get(wyUrl, { headers: {
        "User-Agent": UA,
        "Referer": "https://music.163.com/",
        "Cookie": NETEASE_PLAYLIST_COOKIE,
        "X-FORWARDED-FOR": "123.125.71.1",
        "CLIENT-IP": "123.125.71.1"
      } }).then(function (resp) {
        var data = asObj(resp), p = data.playlist || {};
        var list = p.tracks || [];
        if (!Array.isArray(list)) list = [];
        var items = [];
        list.forEach(function (t) {
          var artists = (t.ar || t.artists || []).map(function (a) { return a.name; }).join("、");
          var al = t.al || t.album || {};
          var item = makeTrack(t.id, t.name, artists, al.name,
            cleanText(al.picUrl || al.pic || ""), num(t.dt, 0) / 1000, "wy");
          if (item) items.push(item);
        });
        return {
          name: cleanText(p.name),
          playlist: {
            artworkUrl: httpsUrl(cleanText(p.coverImgUrl || p.picUrl)),
            description: cleanText(p.description),
            author: cleanText(((p.creator || {}).nickname)),
            trackCount: num(p.trackCount, items.length)
          },
          items: items,
          totalEstimate: num(p.trackCount, items.length),
          nextCursor: null
        };
      }).catch(function (e) {
        log.error("[qingmusic] 网易歌单详情失败: " + e);
        return null;
      });
    }

    // ---- 小狗：酷狗歌单详情（info 取元信息，song 每页 20 首，并发凑满） ----
    if (source === "kg") {
      var infoUrl = "http://mobilecdnbj.kugou.com/api/v5/special/info?specialid=" + encodeURIComponent(id);
      var pages = Math.max(1, Math.ceil(limit / 20));
      var songUrls = [];
      for (var k = 0; k < pages; k++) {
        songUrls.push("http://mobilecdnbj.kugou.com/api/v5/special/song?specialid=" +
          encodeURIComponent(id) + "&page=" + (page + k) + "&limit=20");
      }
      return Promise.all([
        http.get(infoUrl, { headers: { "User-Agent": UA } }).catch(function () { return ""; }),
        Promise.all(songUrls.map(function (u) {
          return http.get(u, { headers: { "User-Agent": UA } }).catch(function () { return ""; });
        }))
      ]).then(function (res) {
        var d = (asObj(res[0]).data) || {};
        var items = [], seen = {}, albumIds = {};
        res[1].forEach(function (resp) {
          var list = (asObj(resp).data || {}).info || [];
          if (!Array.isArray(list)) return;
          list.forEach(function (s) {
            var hash = cleanText(s.hash || s.sqhash || s["320hash"]);
            if (!hash || seen[hash]) return;
            seen[hash] = 1;
            var parts = splitKugouFilename(s.filename);
            var aid = cleanText(s.album_id);
            if (aid && aid !== "0" && !albumIds[aid]) albumIds[aid] = true;
            // 先建占位，封面随后按 album_id 查 album/info 补齐
            var t = makeTrack(hash, parts.title, parts.artist, "", "", s.duration, "kg");
            if (t) { t._albumId = aid; items.push(t); }
          });
        });
        // 酷狗真实封面来自 album/info 的 imgurl（带日期路径），不是 stdmusic/<hash>.jpg（那是默认图）。
        // 按 album_id 去重后并发补齐，失败则留空。
        var aids = Object.keys(albumIds);
        return Promise.all(aids.map(function (aid) {
          return http.get("http://mobilecdn.kugou.com/api/v3/album/info?albumid=" + aid,
            { headers: { "User-Agent": UA } }).then(function (r) {
              return { id: aid, url: cleanText((asObj(r).data || {}).imgurl) };
            }).catch(function () { return { id: aid, url: "" }; });
        })).then(function (covers) {
          var map = {};
          covers.forEach(function (c) { if (c.url) map[c.id] = c.url.replace("{size}", "300"); });
          items.forEach(function (t) {
            var cover = map[t._albumId];
            if (cover && t.metadata) t.metadata.artworkUrl = httpsUrl(cover);
            delete t._albumId;
          });
          return {
            name: cleanText(d.specialname),
            playlist: {
              artworkUrl: httpsUrl(cleanText(d.pic || d.img)),
              description: cleanText(d.intro),
              author: cleanText(d.nickname),
              trackCount: num(d.songcount, items.length)
            },
            items: items,
            totalEstimate: num(d.songcount, items.length),
            nextCursor: null
          };
        });
      }).catch(function (e) {
        log.error("[qingmusic] 酷狗歌单详情失败: " + e);
        return null;
      });
    }

    // ---- 小Q：QQ 官方歌单详情 ----
    if (source === "tx") {
      var txUrl = "https://c.y.qq.com/v8/fcg-bin/fcg_v8_playlist_cp.fcg?id=" +
        encodeURIComponent(id) + "&format=json&newsong=1&platform=jqspaframe.json";
      return http.get(txUrl, { headers: { "User-Agent": UA, "Referer": "https://y.qq.com/" } }).then(function (resp) {
        var data = asObj(asObj(resp).data) || {};
        var cd = data.cdlist || [];
        if (!Array.isArray(cd) || !cd.length) return null;
        var d = cd[0] || {};
        var list = d.songlist || [];
        if (!Array.isArray(list)) list = [];
        var items = [];
        list.slice(0, limit).forEach(function (s) {
          var singers = (s.singer || []).map(function (a) { return a.name; }).join("、");
          var album = asObj(s.album);
          var pic = cleanText(album.mid || album.pmid)
            ? ("https://y.qq.com/music/photo_new/T002R300x300M000" +
                cleanText(album.mid || album.pmid) + ".jpg")
            : "";
          var t = makeTrack(s.mid || s.id, s.title || s.name, singers, album.name,
            pic, s.interval, "tx");
          if (t) items.push(t);
        });
        return {
          name: cleanText(d.dissname),
          playlist: {
            artworkUrl: httpsUrl(cleanText(d.logo || d.picurl)),
            description: cleanText(d.desc),
            author: cleanText(d.nickname || d.creator),
            trackCount: num(d.cur_song_num, items.length)
          },
          items: items,
          totalEstimate: num(d.cur_song_num, items.length),
          nextCursor: null
        };
      }).catch(function (e) {
        log.error("[qingmusic] QQ 歌单详情失败: " + e);
        return null;
      });
    }

    // ---- 小窝：酷我聚合接口 ----
    var url = "https://music.haitangw.cc/music/gedan/kwlist.php?id=" + encodeURIComponent(id) +
      "&page=" + page + "&limit=" + limit + "&type=list";
    return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
      var data = asObj(resp), d = data.data || {};
      var list = d.musicList || [];
      if (!Array.isArray(list)) list = [];
      var items = [];
      list.forEach(function (s) {
        var t = makeTrack(s.rid || s.id, s.name, s.artist, s.album, s.pic, s.duration, "kw");
        if (t) items.push(t);
      });
      return {
        name: cleanText(d.name),
        playlist: {
          artworkUrl: httpsUrl(d.img || d.pic || ""),
          description: cleanText(d.tag || d.desc || ""),
          author: cleanText(d.userName || d.uname || ""),
          trackCount: num(d.total, items.length)
        },
        items: items,
        totalEstimate: num(d.total, items.length),
        nextCursor: null
      };
    }).catch(function (e) {
      log.error("[qingmusic] 酷我歌单详情失败: " + e);
      return null;
    });
  }

  // ============ 注册 7 个平台 provider + 1 个聚合 provider ============
  function makeProvider(source) {
    return {
      tracks: {
        search: function (request) { return searchBySource(source, request); },
        resolve: function (ref, quality) { return resolveBySource(source, ref, quality); },
        lyrics: function (ref) { return lyricsBySource(source, ref); }
      }
    };
  }
  PROVIDER_IDS.forEach(function (source) {
    ctx.providers.register(source, makeProvider(source));
  });
  ctx.providers.register(AGGREGATE_PROVIDER_ID, makeProvider(AGGREGATE_PROVIDER_ID));

  // ============ actions ============
  // 通用音质大小补查：榜单/歌单/历史里的 Song 可能没有 sizeBytes。
  // App 打开下载弹窗时按 source + rid 调用本 action，只用于显示；其它插件不实现则保持“未知大小”。
  function lookupKuwoQualitySizes(rid, title, artist) {
    var empty = { values: [], sizes: {}, sizeLabels: {}, labels: {} };
    function fromQ(q) {
      return {
        values: Object.keys(q.sizes),
        sizes: q.sizes,
        sizeLabels: q.sizeLabels,
        labels: q.labels
      };
    }
    // 歌名兜底：music.pay 查不到 rid 时才用，走 r.s 模糊匹配
    function byTitle() {
      var keyword = cleanText(title) || cleanText(artist);
      if (!keyword) return Promise.resolve(empty);
      var url = "http://search.kuwo.cn/r.s?all=" + encodeURIComponent(keyword) +
        "&ft=music&itemset=web_2013&client=kt&pn=0&rn=30&rformat=json&encoding=utf8";
      return http.get(url, { headers: { "User-Agent": UA } }).then(function (resp) {
        var data = asObj(resp), list = data.abslist || [];
        if (!Array.isArray(list)) list = [list];
        var hit = null, i;
        if (rid) {
          for (i = 0; i < list.length; i++) {
            var cur = String((list[i] && (list[i].MUSICRID || list[i].rid)) || "").replace(/^MUSIC_/, "");
            if (cur === String(rid)) { hit = list[i]; break; }
          }
        }
        if (!hit) {
          for (i = 0; i < list.length; i++) {
            if (cleanText(list[i] && (list[i].NAME || list[i].SONGNAME)) === cleanText(title)) { hit = list[i]; break; }
          }
        }
        if (!hit) hit = list[0];
        var minfo = cleanText(hit && (hit.N_MINFO || hit.MINFO || ""));
        if (!minfo) return empty;
        // 用命中的真实 rid 再查一次 music.pay，尽量拿到完整档位
        var realRid = String((hit && (hit.MUSICRID || hit.rid)) || "").replace(/^MUSIC_/, "");
        if (realRid) {
          return fetchKuwoQualityByRids([realRid]).then(function (byRid) {
            var q = byRid[realRid] || parseKuwoQualitySizes(minfo);
            return fromQ(q);
          });
        }
        return fromQ(parseKuwoQualitySizes(minfo));
      }).catch(function () { return empty; });
    }
    // 有 rid 时直接用 music.pay 精确查询，拿完整档位（母带/HiRes）
    if (rid) {
      return fetchKuwoQualityByRids([rid]).then(function (byRid) {
        var q = byRid[cleanText(rid)];
        if (!q || !Object.keys(q.sizes).length) return byTitle();
        return fromQ(q);
      });
    }
    return byTitle();
  }
  ctx.actions.register("track.quality-sizes", function (input) {
    var raw = asObj(input);
    var source = PROVIDER_IDS.indexOf(cleanText(raw.source)) >= 0 ? cleanText(raw.source) : "kw";
    var rid = cleanText(raw.rid) || cleanText(raw.id);
    var title = cleanText(raw.title) || cleanText(raw.name);
    var artist = cleanText(raw.artist) || cleanText(raw.singer);
    if (source === "kw") return lookupKuwoQualitySizes(rid, title, artist);
    if (source === "kg" || source === "wy" || source === "tx") {
      if (!rid) return Promise.resolve({ values: [], sizes: {}, sizeLabels: {}, labels: {} });
      return fetchQualitySizes(source, rid).then(function (q) {
        return {
          values: Array.isArray(q.values) && q.values.length ? q.values : Object.keys(q.sizes || {}),
          sizes: q.sizes || {}, sizeLabels: q.sizeLabels || {}, labels: q.labels || {}
        };
      });
    }
    // mg/qs：搜索时已带档位与大小；其它情况不伪造数据
    return Promise.resolve({ values: [], sizes: {}, sizeLabels: {}, labels: {} });
  });
  ctx.actions.register("search.hot", function () {
    return Promise.resolve({ list: [
      "起风了", "孤勇者", "晴天", "稻香", "夜曲", "海阔天空", "平凡之路",
      "听", "罗生门", "不会烟花的花火", "可能", "嘲讽", "海底", "芒种"
    ] });
  });
  ctx.actions.register("lyrics.get", function (input) {
    var raw = asObj(input);
    var rid = cleanText(raw.id) || cleanText(raw.songmid);
    var source = PROVIDER_IDS.indexOf(cleanText(raw.source)) >= 0 ? cleanText(raw.source) : "kw";
    var title = cleanText(raw.name) || cleanText(raw.title);
    var artist = cleanText(raw.singer) || cleanText(raw.artist);
    // 复用与 tracks.lyrics 完全相同的按平台精确查询，杜绝串台
    return lyricsBySource(source, {
      id: rid,
      data: { rid: rid, title: title, name: title, artist: artist, singer: artist }
    });
  });
  ctx.actions.register("comments.get", function (input) { return fetchComments(input); });
  ctx.actions.register("comments.hot", function (input) { return fetchComments(input); });
  ctx.actions.register("rank.boards", function (input) { return fetchBoards(input); });
  ctx.actions.register("rank.list", function (input) { return fetchRankList(input); });
  // 各平台歌单广场标签：完全对齐青听原版（标签 id 来自青听 bundle 硬编码）
  // id 是真正传给列表接口的分类值，name 是显示文字。
  var PLAZA_TAGS = {
    // 小窝(酷我)：青听原版 11 个标签，前两个 hot
    kw: {
      hot: [
        { id: "2189", name: "抖音", hot: true }, { id: "1265", name: "经典", hot: true }
      ],
      list: [
        { id: "2200", name: "情歌" }, { id: "2199", name: "BGM" }, { id: "2212", name: "演唱会" },
        { id: "1877", name: "游戏" }, { id: "155", name: "怀旧" }, { id: "621", name: "网络" },
        { id: "2201", name: "合唱" }, { id: "181", name: "ACG" }, { id: "171", name: "儿童" }
      ]
    },
    // 小狗(酷狗)：推荐/最热/最新/热藏/飙升
    kg: {
      hot: [
        { id: "5", name: "推荐", hot: true }, { id: "6", name: "最热", hot: true }
      ],
      list: [
        { id: "7", name: "最新" }, { id: "3", name: "热藏" }, { id: "8", name: "飙升" }
      ]
    },
    // 小云(网易)：华语/流行/摇滚/民谣/电子/说唱/轻音乐/影视原声/ACG/儿童
    wy: {
      hot: [
        { id: "华语", name: "华语", hot: true }, { id: "流行", name: "流行", hot: true }
      ],
      list: [
        { id: "摇滚", name: "摇滚" }, { id: "民谣", name: "民谣" }, { id: "电子", name: "电子" },
        { id: "说唱", name: "说唱" }, { id: "轻音乐", name: "轻音乐" },
        { id: "影视原声", name: "影视原声" }, { id: "ACG", name: "ACG" }, { id: "儿童", name: "儿童" }
      ]
    },
    // 小Q(QQ)：推荐/流行/网络/怀旧/运动/影视/经典/摇滚/情歌
    tx: {
      hot: [
        { id: "10000000", name: "推荐", hot: true }, { id: "167", name: "流行", hot: true }
      ],
      list: [
        { id: "185", name: "网络" }, { id: "59", name: "怀旧" }, { id: "197", name: "运动" },
        { id: "62", name: "影视" }, { id: "18", name: "经典" }, { id: "16", name: "摇滚" },
        { id: "71", name: "情歌" }
      ]
    },
    qs: { hot: [{ id: "精选", name: "精选", hot: true }], list: [] },
    bili: { hot: [{ id: "精选", name: "精选", hot: true }], list: [] },
    mg: { hot: [{ id: "精选", name: "精选", hot: true }], list: [] }
  };
  ctx.actions.register("playlist.tags", function (input) {
    var source = playlistSource(input);
    var conf = PLAZA_TAGS[source] || PLAZA_TAGS.kw;
    return Promise.resolve({
      hotTag: conf.hot.slice(),
      tags: [{ name: "分类", list: conf.list.slice() }],
      sorts: []
    });
  });
  ctx.actions.register("playlist.list", function (input) { return fetchPlaylists(input); });
  ctx.actions.register("playlist.search", function (input) { return fetchPlaylists(input); });
  ctx.actions.register("playlist.detail", function (input) { return fetchPlaylistDetail(input); });

  log.info("[qingmusic] 插件已激活 v4.1 七平台全档位音质版");
};
