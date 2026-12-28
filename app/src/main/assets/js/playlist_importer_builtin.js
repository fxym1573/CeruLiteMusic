/**
 * 内置平台歌单导入器
 *
 * 支持中文分享文案提取 URL、短链 302 展开、按域名自动识别平台、
 * 各平台公开歌单详情接口与酷狗网关签名；平台展示名使用通用平台名。
 * 仅提供歌单导入，不提供搜索/播放/歌词能力。
 */
exports.manifest = {
  manifestVersion: 3,
  id: "builtin-playlist-importer",
  name: "内置歌单导入",
  version: "1.1.0",
  engines: { hostApi: "3", logicRuntime: "ceru-js@1" },
  uses: {
    permissions: [
      { key: "network", name: "网络访问", scope: "歌单平台公开接口", reason: "用于读取平台公开歌单详情与曲目列表" }
    ]
  },
  entry: { logic: { module: "main" } },
  provides: {
    providers: [],
    actions: [],
    importers: [
      {
        id: "builtin-import-auto", providerId: "auto", title: "自动识别",
        description: "粘贴歌单分享文案或链接，自动识别平台并展开短链",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持直接粘贴完整分享文案，会自动提取链接并展开短链"],
        examples: []
      },
      {
        id: "builtin-import-wy", providerId: "wy", title: "网易云",
        description: "粘贴网易云歌单链接、分享文案或 ID，自动提取并展开短链",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持直接粘贴完整分享文案，会自动提取链接", "请确保歌单已公开，私密歌单可能无法读取"],
        examples: [
          { label: "完整链接", value: "https://music.163.com/playlist?id=3778678" },
          { label: "手机链接", value: "https://y.music.163.com/m/playlist?id=3778678" },
          { label: "分享链接", value: "https://163cn.tv/xxxxxx" }
        ]
      },
      {
        id: "builtin-import-kw", providerId: "kw", title: "酷我",
        description: "粘贴酷我歌单链接、分享文案或 ID，自动提取并展开短链",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持直接粘贴完整分享文案，会自动提取链接", "请确保歌单已公开，私密歌单可能无法读取"],
        examples: [
          { label: "完整链接", value: "https://www.kuwo.cn/playlist_detail/12345" },
          { label: "手机链接", value: "https://m.kuwo.cn/newh5app/playlist_detail/12345" }
        ]
      },
      {
        id: "builtin-import-tx", providerId: "tx", title: "QQ",
        description: "粘贴 QQ 音乐歌单链接、分享文案或 ID，自动提取并展开短链",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持直接粘贴完整分享文案，会自动提取链接", "请确保歌单已公开，私密歌单可能无法读取"],
        examples: [
          { label: "完整链接", value: "https://y.qq.com/n/yqq/playlist/74007748.html" },
          { label: "手机链接", value: "https://c.y.qq.com/v8/playsong.html?songlistid=74007748" }
        ]
      },
      {
        id: "builtin-import-kg", providerId: "kg", title: "酷狗",
        description: "粘贴酷狗歌单链接、分享文案或 ID，自动提取并展开短链",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持直接粘贴完整分享文案，会自动提取链接", "请确保歌单已公开，私密歌单可能无法读取"],
        examples: [
          { label: "完整链接", value: "https://www.kugou.com/yy/html/special.html?specialid=12345" },
          { label: "分享链接", value: "https://kglink.com/xxxxxx" }
        ]
      },
      {
        id: "builtin-import-qs", providerId: "qs", title: "汽水",
        description: "粘贴汽水音乐歌单链接、分享文案或 ID，自动提取并展开短链",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持直接粘贴完整分享文案，会自动提取链接"],
        examples: [
          { label: "完整链接", value: "https://music.douyin.com/qishui/share/playlist?playlist_id=123456" }
        ]
      },
      {
        id: "builtin-import-bili", providerId: "bili", title: "哔哩哔哩",
        description: "粘贴 B 站收藏夹链接（含 fid= 或 media_id=），自动提取 ID",
        placeholder: "粘贴歌单链接，系统会自动识别平台",
        instructions: ["支持 https://space.bilibili.com/<uid>/favlist?fid=<id> 格式的公开收藏夹"],
        examples: [
          { label: "完整链接", value: "https://space.bilibili.com/12345/favlist?fid=67890" }
        ]
      }
    ]
  }
};

exports.activate = function (ctx) {
  var requestHttp = ctx.http;
  var http = requestHttp.create({ timeoutMs: 20000 });
  var log = ctx.log;
  var UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36";
  var UA_LINUX = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/60.0.3112.90 Safari/537.36";
  var UA_BOT = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";
  var NETEASE_PLAYLIST_COOKIE = "MUSIC_U=0007A978925988D5B41C4380BDB8E91BD23886F476867BD39EE7B653E5AB8D53878F75577D3D2D30CFD7F016C07B332F84C15E1AF67FAE750CAAFC6A9A26CBF575AD7790F08BC96B4B9291DE806051F18A4A9A332C9946AE6913E1216BCE7B3FACA1F88B37F08179530E4DEB6AF404720C764CF9F9CC7A95622BF775606CC4ABD4B0771C1A846B8BC21017C51C55FC66F6A68855DE7F758CF1BCE0BE43304A52C506ECC5EF324DF6BAE825863D1195D235C6BAF083C31EEC9F26350498FA9431748B44E116C7817DA7F603B56F384441F6CC83E8A9E5BF52B3399A44A29A1D00315C3F0F2428C747E766C5ABEB5B86D0D8F0AA51704418EB52E09201BB016B9DE438DEBF43244805F95B6D3D038345C6E07F1A2CCAC5D71EA487BBB1E2CC61A1D1D6C6661C0C0F52D358B9152ECAF8813BBBF7A3318176CA086732652BEFD8F53E2C287DC0F2EA8BCA1937DEB7E7BBD18BECA04CD2E30FC83E17C1D6D8A70E4176D0D189A78FF084445B75631E6821018A6C0F40DA9FD3C75029530F10EA77E3FB92F153C6E9547B6F5F81905CA3CCC050C600BC2F2E25B7578341AA96B2447B8E92E2EEB13E3CC7C879ACC0A2449787AF;os=pc;appver=8.9.70;";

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
  function strArray(list) {
    if (!Array.isArray(list)) return "";
    return list.map(function (x) { return cleanText((asObj(x)).name || x); }).filter(Boolean).join("、");
  }
  function albumText(item) {
    var al = item.album;
    if (typeof al === "string") return cleanText(al);
    if (al && typeof al === "object") return cleanText(al.name || al.title);
    return cleanText(item.albumName || item.albumTitle || item.album_name || item.albumname);
  }
  function makeTrack(id, title, artist, album, pic, durationSec, source) {
    var rid = String(id || "").trim();
    if (!rid) return null;
    source = source || "wy";
    var artistText = cleanText(artist);
    var artists = artistText ? artistText.split(/[、,，\/]/).map(function (x) { return x.trim(); }).filter(Boolean) : [];
    var name = cleanText(title) || ("曲目 " + rid);
    return {
      ref: { providerId: source, kind: "track", id: rid, data: { source: source, rid: rid, title: name, artist: artistText, name: name, singer: artistText } },
      title: name,
      subtitle: artistText || "未知歌手",
      artists: artists,
      playable: true,
      capabilities: ["resolve", "lyrics", "comments"],
      metadata: {
        artworkUrl: httpsUrl(pic),
        artists: artists,
        durationMs: Math.round(num(durationSec, 0) * 1000),
        album: { title: cleanText(album) }
      }
    };
  }

  // ---------- MD5（酷狗网关签名）----------
  var MD5_K = [
    0xd76aa478,0xe8c7b756,0x242070db,0xc1bdceee,0xf57c0faf,0x4787c62a,0xa8304613,0xfd469501,
    0x698098d8,0x8b44f7af,0xffff5bb1,0x895cd7be,0x6b901122,0xfd987193,0xa679438e,0x49b40821,
    0xf61e2562,0xc040b340,0x265e5a51,0xe9b6c7aa,0xd62f105d,0x02441453,0xd8a1e681,0xe7d3fbc8,
    0x21e1cde6,0xc33707d6,0xf4d50d87,0x455a14ed,0xa9e3e905,0xfcefa3f8,0x676f02d9,0x8d2a4c8a,
    0xfffa3942,0x8771f681,0x6d9d6122,0xfde5380c,0xa4beea44,0x4bdecfa9,0xf6bb4b60,0xbebfbc70,
    0x289b7ec6,0xeaa127fa,0xd4ef3085,0x04881d05,0xd9d4d039,0xe6db99e5,0x1fa27cf8,0xc4ac5665,
    0xf4292244,0x432aff97,0xab9423a7,0xfc93a039,0x655b59c3,0x8f0ccc92,0xffeff47d,0x85845dd1,
    0x6fa87e4f,0xfe2ce6e0,0xa3014314,0x4e0811a1,0xf7537e82,0xbd3af235,0x2ad7d2bb,0xeb86d391
  ];
  var MD5_S = [
    7,12,17,22,7,12,17,22,7,12,17,22,7,12,17,22,
    5,9,14,20,5,9,14,20,5,9,14,20,5,9,14,20,
    4,11,16,23,4,11,16,23,4,11,16,23,4,11,16,23,
    6,10,15,21,6,10,15,21,6,10,15,21,6,10,15,21
  ];
  function md5hex(input) {
    var s = String(input == null ? "" : input);
    var bytes = [], i;
    for (i = 0; i < s.length; i++) bytes.push(s.charCodeAt(i) & 0xff);
    var origLen = bytes.length;
    bytes.push(0x80);
    while (bytes.length % 64 !== 56) bytes.push(0);
    var bitLen = origLen * 8;
    for (i = 0; i < 8; i++) bytes.push(Math.floor(bitLen / Math.pow(256, i)) & 0xff);
    var a = 0x67452301, b = 0xefcdab89, c = 0x98badcfe, d = 0x10325476;
    for (var off = 0; off < bytes.length; off += 64) {
      var M = [];
      for (var t = 0; t < 16; t++) {
        M[t] = (bytes[off + t * 4]) | (bytes[off + t * 4 + 1] << 8) | (bytes[off + t * 4 + 2] << 16) | (bytes[off + t * 4 + 3] << 24);
      }
      var A = a, B = b, C = c, D = d;
      for (var g = 0; g < 64; g++) {
        var F, idx;
        if (g < 16) { F = (B & C) | (~B & D); idx = g; }
        else if (g < 32) { F = (D & B) | (~D & C); idx = (5 * g + 1) % 16; }
        else if (g < 48) { F = B ^ C ^ D; idx = (3 * g + 5) % 16; }
        else { F = C ^ (B | ~D); idx = (7 * g) % 16; }
        var sum = (A + F + MD5_K[g] + M[idx]) | 0;
        var rot = (sum << MD5_S[g]) | (sum >>> (32 - MD5_S[g]));
        var tmp = D;
        D = C; C = B; B = (B + rot) | 0; A = tmp;
      }
      a = (a + A) | 0; b = (b + B) | 0; c = (c + C) | 0; d = (d + D) | 0;
    }
    return [a, b, c, d].map(function (v) {
      var s2 = "";
      for (var k = 0; k < 4; k++) s2 += ("0" + ((v >>> (k * 8)) & 0xff).toString(16)).slice(-2);
      return s2;
    }).join("");
  }

  // ---------- 歌单链接解析 ----------
  function extractUrl(text) {
    var m = String(text || "").match(/https?:\/\/[^\s"'<>]+/i);
    return m ? m[0].replace(/[，。！？、；：）】》]+$/, "") : "";
  }
  function detectExternalPlaylistSource(text) {
    var url = extractUrl(text);
    if (!url) return "";
    var lower = url.toLowerCase();
    if (/qishui\.douyin\.com|music\.douyin\.com\/qishui|douyin\.com/i.test(lower)) return "qs";
    if (/space\.bilibili\.com\/\d+\/favlist/i.test(lower) && /[?&](?:fid|media_id)=\d+/i.test(lower)) return "bili";
    if (/music\.163\.com|163cn\.tv|y\.music\.163\.com/i.test(lower)) return "wy";
    if (/kuwo\.cn|playlist_detail\//i.test(lower)) return "kw";
    if (/y\.qq\.com|c\.y\.qq\.com|i\.y\.qq\.com|qq\.cn|sqq\.com/i.test(lower)) return "tx";
    if (/kugou\.com|kglink\.com/i.test(lower)) return "kg";
    return "";
  }
  function extractNumericQuery(text, keys) {
    for (var i = 0; i < keys.length; i++) {
      var m = new RegExp("[?&]" + keys[i] + "=(\\d+)", "i").exec(text);
      if (m) return m[1];
    }
    return "";
  }
  // 通过 ctx.http.request 获取重定向后的最终 url（http.get 只返回 body）
  function resolveRedirectUrl(url) {
    if (!url) return Promise.resolve("");
    return requestHttp.request({
      url: url,
      method: "GET",
      headers: { "User-Agent": "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36" },
      timeoutMs: 15000
    }).then(function (resp) {
      return cleanText(asObj(resp).url || url);
    }).catch(function () { return ""; });
  }
  function isShortLink(url) {
    return /(?:163cn\.tv|qq\.cn|sqq\.com|kglink\.com|url\.cn|t\.cn|dwz\.cn)/i.test(url);
  }
  function extractPlaylistIdBySource(text, source) {
    var s = cleanText(text);
    if (!s) return "";
    if (/^\d+$/.test(s)) return s;
    var m = null;
    if (source === "wy") {
      m = s.match(/playlist\/(\d+)/i);
      if (!m) { var w = extractNumericQuery(s, ["disstid", "id"]); if (w) return w; }
    } else if (source === "kw") {
      m = s.match(/playlist_detail\/(\d+)/i);
      if (!m) { var k = extractNumericQuery(s, ["pid", "id"]); if (k) return k; }
    } else if (source === "tx") {
      m = s.match(/\/playlist\/([A-Za-z0-9]+)(?:\.html)?/i) || s.match(/[?&](?:id|songlistid)=([A-Za-z0-9]+)/i);
    } else if (source === "kg") {
      m = s.match(/[?&](?:specialid|global_specialid)=(\d+)/i) || s.match(/\/special\/(\d+)/i);
      if (!m) { var g = extractNumericQuery(s, ["specialid", "global_collection_id"]); if (g) return g; }
    } else if (source === "qs") {
      m = s.match(/playlist\/(\d+)/i) || s.match(/[?&]playlist_id=(\d+)/i);
    } else if (source === "bili") {
      m = s.match(/[?&](?:fid|media_id)=(\d+)/i) || s.match(/\/favlist\/(\d+)/i);
    }
    if (m) return m[1];
    var fallback = s.match(/\b\d{6,}\b/);
    return fallback ? fallback[0] : "";
  }
  function resolvePlaylistId(input, source) {
    var text = cleanText(input);
    if (!text) return Promise.resolve("");
    var url = extractUrl(text);
    if (!url) {
      if (/^\d+$/.test(text)) return Promise.resolve(text);
      var bare = text.match(/(?:163cn\.tv|qq\.cn|sqq\.com|kglink\.com)\/[^\s]+/i);
      if (bare) return resolveRedirectUrl("https://" + bare[0]).then(function (finalUrl) {
        return extractPlaylistIdBySource(finalUrl, source);
      });
      return Promise.resolve("");
    }
    var direct = extractPlaylistIdBySource(url, source);
    if (direct && !isShortLink(url)) return Promise.resolve(direct);
    return resolveRedirectUrl(url).then(function (finalUrl) {
      return extractPlaylistIdBySource(finalUrl || url, source) || direct;
    });
  }

  // ---------- 酷狗网关请求 ----------
  function kgImplodeParams(params) {
    return Object.keys(params).sort().map(function (k) {
      var v = params[k];
      return k + "=" + (Array.isArray(v) ? JSON.stringify(v) : String(v));
    }).join("");
  }
  function kgSignedUrl(path, bizParams) {
    var now = Date.now();
    var dfid = "-" + now + "-" + Math.floor(Math.random() * 100000);
    var mid = md5hex(dfid);
    var uuid = md5hex(dfid + mid);
    var clienttime = Math.floor(now / 1000);
    var token = md5hex("11111111111111111111" + clienttime);
    var params = {
      dfid: dfid, mid: mid, uuid: uuid, appid: 1005, clientver: 12429,
      userid: 111111, clienttime: clienttime, token: token
    };
    Object.keys(bizParams || {}).forEach(function (k) { params[k] = bizParams[k]; });
    params["signature"] = md5hex("OIlwieks28dk2k092lksi2UIkp" + kgImplodeParams(params) + "OIlwieks28dk2k092lksi2UIkp");
    var qs = Object.keys(params).sort().map(function (k) {
      return encodeURIComponent(k) + "=" + encodeURIComponent(String(params[k]));
    }).join("&");
    return "https://gateway.kugou.com" + path + (path.indexOf("?") >= 0 ? "&" : "?") + qs;
  }
  function kgGateway(path, bizParams, router) {
    return http.get(kgSignedUrl(path, bizParams), {
      headers: {
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.124 Safari/537.36",
        "X-Fixed-IP": "121.12.162.142",
        "X-Router": router || "pubsongscdn.kugou.com"
      }
    }).then(function (resp) {
      var body = asObj(resp);
      if (typeof body.body === "string") { try { return JSON.parse(body.body); } catch (e) {} }
      return body;
    });
  }

  // ---------- 6 平台歌单详情 ----------
  function fetchWy(id, page, limit) {
    var url = "https://music.163.com/api/v6/playlist/detail?s=0&id=" + encodeURIComponent(id) +
      "&n=" + Math.max(limit, 1000) + "&t=0";
    return http.get(url, { headers: {
      "User-Agent": UA_LINUX,
      "Referer": "https://music.163.com/",
      "Cookie": NETEASE_PLAYLIST_COOKIE,
      "X-FORWARDED-FOR": "123.125.71.1",
      "CLIENT-IP": "123.125.71.1"
    } }).then(function (resp) {
      var root = asObj(resp);
      var p = asObj(root.playlist || root.result);
      if (!p.name && !p.tracks && !p.trackIds) return null;
      var tracks = Array.isArray(p.tracks) ? p.tracks : [];
      var trackIds = Array.isArray(p.trackIds) ? p.trackIds : [];
      function convertTrack(t) {
        var artists = strArray(t.ar || t.artists);
        var al = asObj(t.al || t.album);
        var alia = Array.isArray(t.alia) && t.alia.length ? (" (" + t.alia.join("-") + ")") : "";
        var pic = al.picUrl ? (httpsUrl(al.picUrl) + "?param=140y140") : "";
        return makeTrack(t.id, cleanText(t.name) + alia, artists, al.name, pic, num(t.dt, 0) / 1000, "wy");
      }
      var items = tracks.map(convertTrack).filter(Boolean);
      var total = num(p.trackCount, Math.max(trackIds.length, items.length));
      var result = {
        name: cleanText(p.name),
        artworkUrl: httpsUrl(p.coverImgUrl || p.picUrl),
        description: cleanText(p.description),
        author: cleanText(asObj(p.creator).nickname),
        items: items,
        totalEstimate: total,
        nextCursor: null
      };
      // tracks 少于 trackIds 时按 200 首分片补全
      if (trackIds.length > tracks.length && trackIds.length <= 4000) {
        var missing = trackIds.slice(tracks.length).map(function (t) { return t.id; });
        var chunks = [];
        for (var i = 0; i < missing.length; i += 200) chunks.push(missing.slice(i, i + 200));
        return Promise.all(chunks.map(function (chunk) {
          return http.get("https://music.163.com/api/song/detail?ids=" + chunk.join(","), {
            headers: { "User-Agent": UA_LINUX, "Cookie": NETEASE_PLAYLIST_COOKIE, "Referer": "https://music.163.com/" }
          }).then(function (r) { return asObj(r).songs || []; }).catch(function () { return []; });
        })).then(function (groups) {
          groups.forEach(function (list) {
            list.forEach(function (t) { var item = convertTrack(t); if (item) items.push(item); });
          });
          result.items = items;
          return result;
        });
      }
      return result;
    }).catch(function (e) { log.error("[builtin-importer] 网易云歌单失败: " + e); return null; });
  }

  function fetchKw(id, page, limit) {
    function callPage(pn) {
      var url = "https://m.kuwo.cn/newh5app/wapi/api/www/playlist/playListInfo?pid=" +
        encodeURIComponent(id) + "&pn=" + pn + "&rn=500";
      return http.get(url, { headers: { "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/113.0.0.0 Safari/537.36 Edg/113.0.1774.50" } })
        .then(function (r) { return asObj(r); }).catch(function () { return {}; });
    }
    return callPage(1).then(function (first) {
      if (num(first.code, 0) !== 200 || !first.data) return null;
      var d = asObj(first.data);
      var total = num(d.total, (d.musicList || []).length);
      var pages = Math.min(Math.max(1, Math.ceil(Math.max(total, (d.musicList || []).length) / 500)), 20);
      var requests = [Promise.resolve(first)];
      for (var p = 2; p <= pages; p++) requests.push(callPage(p));
      return Promise.all(requests).then(function (responses) {
        var items = [], seen = {};
        responses.forEach(function (resp) {
          var body = asObj(resp);
          var data = asObj(body.data);
          var list = data.musicList;
          if (!Array.isArray(list)) return;
          list.forEach(function (s) {
            var rid = cleanText(s.rid);
            var key = rid || (cleanText(s.name) + ":" + cleanText(s.artist));
            if (!key || seen[key]) return;
            seen[key] = 1;
            var pic = cleanText(s.pic).replace(/\/\d{3,}\//, "/120/");
            var item = makeTrack(rid || key, s.name, s.artist, albumText(s), pic, num(s.duration, 0), "kw");
            if (item) items.push(item);
          });
        });
        var img = cleanText(d.img).replace(/^http:\/\//i, "https://").replace("kwcdn.kuwo.cn", "kuwo.cn").replace(/\/\d{3,}\//, "/120/");
        return {
          name: cleanText(d.name),
          artworkUrl: httpsUrl(img),
          description: cleanText(d.desc || d.info),
          author: cleanText(d.userName),
          items: items,
          totalEstimate: total,
          nextCursor: null
        };
      });
    }).catch(function (e) { log.error("[builtin-importer] 酷我歌单失败: " + e); return null; });
  }

  function fetchTx(id) {
    var url = "https://c.y.qq.com/v8/fcg-bin/fcg_v8_playlist_cp.fcg?id=" +
      encodeURIComponent(id) + "&format=json&newsong=1&platform=jqspaframe.json";
    return http.get(url, { headers: {
      "User-Agent": UA_CHROME,
      "Referer": "https://y.qq.com/n/yqq/playlist/" + encodeURIComponent(id) + ".html",
      "origin": "https://y.qq.com"
    } }).then(function (resp) {
      var root = asObj(resp);
      if (root.code !== 0 && Number(root.code) !== 0) return null;
      var cd = (asObj(root.data).cdlist || [])[0];
      if (!cd) return null;
      var list = Array.isArray(cd.songlist) ? cd.songlist : [];
      var items = list.map(function (s) {
        var singers = strArray(s.singer) || "未知艺术家";
        var al = asObj(s.album);
        var pic = al.mid ? ("https://y.qq.com/music/photo_new/T002R150x150M000" + cleanText(al.mid) + ".jpg?max_age=2592000") : "";
        var title = cleanText(s.name);
        var sub = cleanText(s.subtitle);
        if (sub) title += " (" + sub + ")";
        else if (cleanText(s.title) && cleanText(s.title) !== title) title = cleanText(s.title);
        return makeTrack(s.mid || s.id, title, singers, albumText(s), pic, num(s.interval, 0), "tx");
      }).filter(Boolean);
      return {
        name: cleanText(cd.dissname),
        artworkUrl: httpsUrl(cd.logo || cd.picurl),
        description: cleanText(cd.desc),
        author: cleanText(cd.nickname),
        items: items,
        totalEstimate: num(cd.songnum, items.length),
        nextCursor: null
      };
    }).catch(function (e) { log.error("[builtin-importer] QQ 歌单失败: " + e); return null; });
  }

  function parseKgSong(s) {
    var hash = cleanText(s.hash || s.sqhash || s["320hash"] || s.album_audio_id);
    var filename = cleanText(s.filename || s.songname || s.name);
    var i = filename.indexOf(" - ");
    var artist = i > 0 ? filename.slice(0, i).trim() : cleanText(s.singername || s.author);
    var title = i > 0 ? filename.slice(i + 3).trim() : filename;
    return makeTrack(hash || filename, title, artist, albumText(s), cleanText(s.imgurl || s.pic), num(s.duration, 0), "kg");
  }
  function fetchKg(id) {
    // 酷狗网关 /v2/get_other_list_file（带 Android 签名）
    return kgGateway("/v2/get_other_list_file", {
      type: 1, module: "CloudMusic", page: 1, pagesize: 500,
      global_collection_id: id, specialid: 0, need_sort: 1, area_code: 1
    }, "pubsongscdn.kugou.com").then(function (resp) {
      var d = asObj(resp.data || resp);
      var songInfo = [];
      if (Array.isArray(d.lists) && d.lists.length) {
        var firstList = asObj(d.lists[0]);
        if (Array.isArray(firstList.info)) songInfo = firstList.info;
        else if (Array.isArray(firstList.songs)) songInfo = firstList.songs;
      }
      if (!songInfo.length && Array.isArray(d.info)) songInfo = d.info;
      if (!songInfo.length && Array.isArray(d.songlist)) songInfo = d.songlist;
      if (!songInfo.length) return null;
      var meta = {};
      if (d.info && !Array.isArray(d.info)) meta = asObj(d.info);
      else if (Array.isArray(d.lists) && d.lists.length) {
        var l0 = asObj(d.lists[0]);
        if (l0.info && !Array.isArray(l0.info)) meta = asObj(l0.info);
      }
      var items = songInfo.map(parseKgSong).filter(Boolean);
      return {
        name: cleanText(meta.specialname || meta.name || d.specialname),
        artworkUrl: httpsUrl(meta.pic || meta.img || d.pic),
        description: cleanText(meta.intro || d.intro),
        author: cleanText(meta.nickname || d.nickname),
        items: items,
        totalEstimate: num(meta.songcount || d.songcount, items.length),
        nextCursor: null
      };
    }).catch(function (e) {
      log.warn("[builtin-importer] 酷狗网关失败，回退旧接口: " + e);
      return null;
    }).then(function (result) {
      if (result && result.items.length) return result;
      // 回退已验证的 mobilecdnbj 接口
      var infoUrl = "http://mobilecdnbj.kugou.com/api/v5/special/info?specialid=" + encodeURIComponent(id);
      var songUrl = "http://mobilecdnbj.kugou.com/api/v5/special/song?specialid=" + encodeURIComponent(id) + "&page=1&limit=100";
      return Promise.all([
        http.get(infoUrl, { headers: { "User-Agent": UA_CHROME } }).catch(function () { return {}; }),
        http.get(songUrl, { headers: { "User-Agent": UA_CHROME } }).catch(function () { return {}; })
      ]).then(function (res) {
        var d = asObj(asObj(res[0]).data);
        var list = asObj(asObj(res[1]).data).info || [];
        var items = (Array.isArray(list) ? list : []).map(function (s) {
          var filename = cleanText(s.filename);
          var i = filename.indexOf(" - ");
          return makeTrack(cleanText(s.hash || s.sqhash || s["320hash"]), i > 0 ? filename.slice(i + 3).trim() : filename,
            i > 0 ? filename.slice(0, i).trim() : "", "", "", num(s.duration, 0), "kg");
        }).filter(Boolean);
        return {
          name: cleanText(d.specialname),
          artworkUrl: httpsUrl(d.pic || d.img),
          description: cleanText(d.intro),
          author: cleanText(d.nickname),
          items: items,
          totalEstimate: num(d.songcount, items.length),
          nextCursor: null
        };
      });
    });
  }

  function fetchQs(id) {
    // 汽水音乐网页内嵌 _ROUTER_DATA
    var url = "https://music.douyin.com/qishui/share/playlist?playlist_id=" + encodeURIComponent(id);
    return http.get(url, { headers: { "User-Agent": UA_BOT } }).then(function (resp) {
      var html = typeof resp === "string" ? resp : "";
      if (!html) return null;
      var start = html.indexOf("_ROUTER_DATA = ");
      if (start < 0) return null;
      start += "_ROUTER_DATA = ".length;
      var end = html.indexOf(";\nfunction runWindowFn", start);
      if (end < 0) end = html.indexOf(";</script>", start);
      if (end < 0) end = html.indexOf(";", start);
      if (end < 0) return null;
      var raw = html.slice(start, end).trim();
      try { raw = decodeURIComponent(raw); } catch (e) {}
      var router = JSON.parse(raw);
      var page = asObj(asObj(router.loaderData).playlist_page);
      var info = asObj(page.playlistInfo);
      var list = Array.isArray(page.medias) ? page.medias : [];
      var items = list.map(function (m) {
        var pic = asObj(m.cover).url || m.cover || m.pic;
        return makeTrack(m.rid || m.id || m.mid, m.title || m.name, strArray(m.artists), albumText(m), pic, num(m.duration, 0), "qs");
      }).filter(Boolean);
      return {
        name: cleanText(info.name || info.title),
        artworkUrl: httpsUrl(asObj(info.cover).url || info.cover),
        description: cleanText(info.desc || info.description),
        author: cleanText(asObj(info.creator).name || info.user_name),
        items: items,
        totalEstimate: num(info.song_count || info.total, items.length),
        nextCursor: null
      };
    }).catch(function (e) { log.error("[builtin-importer] 汽水歌单失败: " + e); return null; });
  }

  function fetchBili(id, page) {
    var qs = "media_id=" + encodeURIComponent(id) + "&pn=" + page + "&ps=20&order=mtime&type=0&tid=0&platform=web&jsonp=jsonp";
    return http.get("https://api.bilibili.com/x/v3/fav/resource/list?" + qs, {
      headers: { "User-Agent": UA_CHROME, "Referer": "https://www.bilibili.com/" }
    }).then(function (resp) {
      var root = asObj(resp);
      if (root.code !== 0 && Number(root.code) !== 0) return null;
      var d = asObj(root.data);
      var info = asObj(d.info);
      var medias = Array.isArray(d.medias) ? d.medias : [];
      var items = medias.filter(function (m) { return num(m.type, 0) === 2 || !m.type; }).map(function (m) {
        var upper = asObj(m.upper);
        return makeTrack(cleanText(m.bvid || m.id), m.title, upper.name || cleanText(m.author),
          "", asObj(m.cover).url || m.cover, num(m.duration, 0), "bili");
      }).filter(Boolean);
      return {
        name: cleanText(info.title) || "哔哩哔哩收藏夹",
        artworkUrl: httpsUrl(info.cover),
        description: cleanText(info.intro),
        author: cleanText(asObj(info.upper).name),
        items: items,
        totalEstimate: num(info.media_count, items.length),
        nextCursor: (d.has_more && items.length > 0) ? ("page:" + (page + 1)) : null
      };
    }).catch(function (e) { log.error("[builtin-importer] B站收藏夹失败: " + e); return null; });
  }

  function fetchPlaylistDetail(source, id, page, limit) {
    if (source === "wy") return fetchWy(id, page, limit);
    if (source === "kw") return fetchKw(id, page, limit);
    if (source === "tx") return fetchTx(id);
    if (source === "kg") return fetchKg(id);
    if (source === "qs") return fetchQs(id);
    if (source === "bili") return fetchBili(id, page);
    return Promise.resolve(null);
  }

  // ---------- 注册导入器 ----------
  var IMPORTER_SOURCES = {
    "builtin-import-auto": "auto",
    "builtin-import-wy": "wy",
    "builtin-import-kw": "kw",
    "builtin-import-tx": "tx",
    "builtin-import-kg": "kg",
    "builtin-import-qs": "qs",
    "builtin-import-bili": "bili"
  };
  Object.keys(IMPORTER_SOURCES).forEach(function (importerId) {
    var source = IMPORTER_SOURCES[importerId];
    ctx.playlistImporters.register(importerId, {
      getTracks: function (request) {
        var raw = asObj(request);
        var input = cleanText(raw.value);
        var fixedSource = source === "auto" ? (detectExternalPlaylistSource(input) || "") : source;
        if (!fixedSource) {
          return Promise.resolve({ error: { code: "INVALID_INPUT", message: "无法自动识别歌单平台，请手动选择" } });
        }
        return resolvePlaylistId(input, fixedSource).then(function (id) {
          if (!id) {
            return { error: { code: "INVALID_INPUT", message: "短链接解析失败，请粘贴完整的歌单链接" } };
          }
          var cursor = cleanText(raw.cursor);
          var page = 1;
          if (cursor) {
            var cp = /^page:(\d+)$/.exec(cursor);
            if (!cp) return { name: "", items: [], nextCursor: null };
            page = Number(cp[1]) || 1;
          }
          return fetchPlaylistDetail(fixedSource, id, page, num(raw.limit, 100)).then(function (detail) {
            if (!detail || !detail.items || !detail.items.length) {
              return { error: { code: "FETCH_FAILED", message: "获取歌单详情失败，请检查链接或稍后重试" } };
            }
            return {
              name: cleanText(detail.name),
              items: detail.items,
              nextCursor: detail.nextCursor || null,
              totalEstimate: detail.totalEstimate
            };
          });
        }).catch(function (e) {
          log.error("[builtin-importer] 导入歌单失败 " + importerId + ": " + e);
          return { error: { code: "FETCH_FAILED", message: "导入歌单失败：" + e } };
        });
      }
    });
  });
  log.info("[builtin-importer] 已激活内置平台歌单导入器");
};
