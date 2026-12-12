#include "pbx.h"
#include "g711.h"
#include "md5.h"

#include <android/log.h>
#include <arpa/inet.h>
#include <fcntl.h>
#include <ifaddrs.h>
#include <netinet/in.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <map>
#include <mutex>
#include <random>
#include <sstream>
#include <thread>
#include <vector>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "OpenStudioPBX", __VA_ARGS__)

namespace {

constexpr int kQueueCap = 16000;

std::string lowerCopy(std::string s) {
    for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
}

std::string trim(const std::string& s) {
    size_t a = 0;
    while (a < s.size() && std::isspace(static_cast<unsigned char>(s[a]))) ++a;
    size_t b = s.size();
    while (b > a && std::isspace(static_cast<unsigned char>(s[b - 1]))) --b;
    return s.substr(a, b - a);
}

std::string hexRandom(size_t nbytes) {
    static thread_local std::mt19937 rng{std::random_device{}()};
    std::uniform_int_distribution<int> dist(0, 15);
    static const char* kHex = "0123456789abcdef";
    std::string out(nbytes * 2, '0');
    for (char& c : out) c = kHex[dist(rng)];
    return out;
}

std::string localIpv4() {
    ifaddrs* ifs = nullptr;
    if (getifaddrs(&ifs) != 0) return "127.0.0.1";
    std::string found = "127.0.0.1";
    for (auto* p = ifs; p; p = p->ifa_next) {
        if (!p->ifa_addr || p->ifa_addr->sa_family != AF_INET) continue;
        char buf[64];
        auto* in = reinterpret_cast<sockaddr_in*>(p->ifa_addr);
        if (!inet_ntop(AF_INET, &in->sin_addr, buf, sizeof(buf))) continue;
        if (std::strcmp(buf, "127.0.0.1") != 0) {
            found = buf;
            break;
        }
    }
    freeifaddrs(ifs);
    return found;
}

int bindUdp(int port) {
    int fd = ::socket(AF_INET, SOCK_DGRAM, 0);
    if (fd < 0) return -1;
    int yes = 1;
    setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, sizeof(yes));
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(static_cast<uint16_t>(port));
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0) {
        close(fd);
        return -1;
    }
    return fd;
}

struct SipMsg {
    std::string method;
    int status = 0;
    std::string uri;
    std::map<std::string, std::string> hdr;
    std::string body;
};

SipMsg parseSip(const std::string& raw) {
    SipMsg msg;
    const auto separator = raw.find("\r\n\r\n");
    if (separator == std::string::npos) return msg;
    std::istringstream headers(raw.substr(0, separator));
    std::string line;
    if (!std::getline(headers, line)) return msg;
    std::istringstream first(line);
    std::string a, b, c;
    first >> a >> b >> c;
    if (a.rfind("SIP/", 0) == 0) msg.status = std::atoi(b.c_str());
    else { msg.method = a; msg.uri = b; }
    while (std::getline(headers, line)) {
        auto pos = line.find(':');
        if (pos == std::string::npos) continue;
        auto key = lowerCopy(trim(line.substr(0, pos)));
        auto val = trim(line.substr(pos + 1));
        if (!msg.hdr.count(key)) msg.hdr[key] = val;
    }
    msg.body = raw.substr(separator + 4);
    auto cl = msg.hdr.find("content-length");
    if (cl != msg.hdr.end()) {
        const auto& length = cl->second;
        if (length.empty() || !std::all_of(length.begin(), length.end(),
                [](unsigned char ch) { return std::isdigit(ch); })) return SipMsg{};
        try {
            const auto n = std::stoul(length);
            if (n > msg.body.size()) return SipMsg{};
            msg.body.resize(n);
        } catch (const std::exception&) { return SipMsg{}; }
    }
    return msg;
}

std::string hdr(const SipMsg& msg, const std::string& key) {
    auto it = msg.hdr.find(key);
    return it == msg.hdr.end() ? std::string() : it->second;
}

std::string sipUser(const std::string& value) {
    auto sip = value.find("sip:");
    if (sip == std::string::npos) return {};
    sip += 4;
    size_t end = sip;
    while (end < value.size() && value[end] != '@' && value[end] != '>' && value[end] != ';') ++end;
    return value.substr(sip, end - sip);
}

std::string tagOf(const std::string& value) {
    auto pos = value.find("tag=");
    if (pos == std::string::npos) return {};
    pos += 4;
    size_t end = pos;
    while (end < value.size() && value[end] != ';' && value[end] != ' ') ++end;
    return value.substr(pos, end - pos);
}

std::map<std::string, std::string> parseAuth(const std::string& value) {
    std::map<std::string, std::string> out;
    std::string rest = value;
    auto sp = rest.find(' ');
    if (sp != std::string::npos) rest = rest.substr(sp + 1);
    std::string token;
    bool inQuote = false;
    for (size_t i = 0; i <= rest.size(); ++i) {
        char c = i == rest.size() ? ',' : rest[i];
        if (c == '"') {
            inQuote = !inQuote;
            token.push_back(c);
            continue;
        }
        if (c == ',' && !inQuote) {
            auto eq = token.find('=');
            if (eq != std::string::npos) {
                auto k = lowerCopy(trim(token.substr(0, eq)));
                auto v = trim(token.substr(eq + 1));
                if (v.size() >= 2 && v.front() == '"' && v.back() == '"') v = v.substr(1, v.size() - 2);
                out[k] = v;
            }
            token.clear();
        } else {
            token.push_back(c);
        }
    }
    return out;
}

bool sdpAudio(const std::string& body, std::string& ip, int& port) {
    ip.clear();
    port = 0;
    std::istringstream in(body);
    std::string line;
    while (std::getline(in, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.rfind("c=IN IP4 ", 0) == 0) ip = trim(line.substr(9));
        if (line.rfind("m=audio ", 0) == 0) {
            std::istringstream ms(line.substr(8));
            ms >> port;
        }
    }
    return port > 0 && !ip.empty();
}

void pushSamples(std::deque<int16_t>& q, const int16_t* pcm, int count) {
    for (int i = 0; i < count; ++i) q.push_back(pcm[i]);
    while (static_cast<int>(q.size()) > kQueueCap) q.pop_front();
}

int popSamples(std::deque<int16_t>& q, int16_t* dst, int count) {
    int n = std::min(count, static_cast<int>(q.size()));
    for (int i = 0; i < n; ++i) {
        dst[i] = q.front();
        q.pop_front();
    }
    return n;
}

int16_t mixSample(int16_t a, int16_t b) {
    int s = static_cast<int>(a) + static_cast<int>(b);
    if (s > 32767) return 32767;
    if (s < -32768) return -32768;
    return static_cast<int16_t>(s);
}

}  // namespace

struct PbxCore::Impl {
    struct Extension {
        std::string user;
        std::string password;
        std::string display;
        bool registered = false;
        std::string contactHost;
        int contactPort = 0;
        std::chrono::steady_clock::time_point expires{};
    };

    struct Channel {
        int id = 0;
        std::string kind;
        std::string tag;
        int bridgeTo = -1;
        bool alive = true;
        int rtpSock = -1;
        int rtpPort = 0;
        sockaddr_in rtpPeer{};
        bool rtpPeerKnown = false;
        sockaddr_in sipPeer{};
        bool sipPeerKnown = false;
        uint16_t seq = 1;
        uint32_t ts = 0;
        uint32_t ssrc = 0;
        std::vector<int16_t> rtpPartial;
        std::deque<int16_t> fromPeer;
        std::deque<int16_t> inject;
        bool outbound = false;
        bool confirmed = false;
        std::string callId;
        std::string localTag;
        std::string remoteTag;
        std::string localUri;
        std::string remoteUri;
        std::string remoteTarget;
        int cseq = 1;
        int lastDtmf = -1;
    };

    int sipSock = -1;
    int sipPort = 0;
    std::string localIp = "127.0.0.1";
    std::atomic<bool> running{false};
    std::thread worker;
    mutable std::mutex mu;
    std::string error;
    std::map<std::string, Extension> extensions;
    std::vector<Channel> channels;
    std::deque<std::string> events;
    std::deque<std::string> nonces;
    int nextId = 1;

    void emit(const std::string& event) { events.push_back(event); }

    Channel* find(int id) {
        for (auto& ch : channels) if (ch.id == id && ch.alive) return &ch;
        return nullptr;
    }

    Channel* findByCallId(const std::string& callId) {
        for (auto& ch : channels) if (ch.alive && ch.callId == callId) return &ch;
        return nullptr;
    }

    void sendTo(const sockaddr_in& dest, const std::string& payload) {
        if (sipSock < 0 || payload.empty()) return;
        sendto(sipSock, payload.data(), payload.size(), 0, reinterpret_cast<const sockaddr*>(&dest), sizeof(dest));
    }

    std::string sdpFor(const Channel& ch) const {
        std::ostringstream body;
        body << "v=0\r\n"
             << "o=- " << ch.id << " 1 IN IP4 " << localIp << "\r\n"
             << "s=OpenStudio\r\n"
             << "c=IN IP4 " << localIp << "\r\n"
             << "t=0 0\r\n"
             << "m=audio " << ch.rtpPort << " RTP/AVP 0 101\r\n"
             << "a=rtpmap:0 PCMU/8000\r\n"
             << "a=rtpmap:101 telephone-event/8000\r\n"
             << "a=fmtp:101 0-15\r\n"
             << "a=ptime:20\r\n"
             << "a=sendrecv\r\n";
        return body.str();
    }

    void openRtp(Channel& ch) {
        for (int port = 18000 + (ch.id * 2); port < 22000; port += 2) {
            int fd = bindUdp(port);
            if (fd < 0) continue;
            ch.rtpSock = fd;
            ch.rtpPort = port;
            ch.ssrc = static_cast<uint32_t>(ch.id * 2654435761u);
            return;
        }
        error = "No RTP port available";
    }

    void sendRtp(Channel& ch, const int16_t* pcm, int count) {
        if (ch.rtpSock < 0 || !ch.rtpPeerKnown || count <= 0) return;
        ch.rtpPartial.insert(ch.rtpPartial.end(), pcm, pcm + count);
        while (ch.rtpPartial.size() >= 160) {
            uint8_t packet[12 + 160];
            std::memset(packet, 0, sizeof(packet));
            packet[0] = 0x80;
            packet[1] = 0x00;
            packet[2] = static_cast<uint8_t>(ch.seq >> 8);
            packet[3] = static_cast<uint8_t>(ch.seq);
            packet[4] = static_cast<uint8_t>(ch.ts >> 24);
            packet[5] = static_cast<uint8_t>(ch.ts >> 16);
            packet[6] = static_cast<uint8_t>(ch.ts >> 8);
            packet[7] = static_cast<uint8_t>(ch.ts);
            packet[8] = static_cast<uint8_t>(ch.ssrc >> 24);
            packet[9] = static_cast<uint8_t>(ch.ssrc >> 16);
            packet[10] = static_cast<uint8_t>(ch.ssrc >> 8);
            packet[11] = static_cast<uint8_t>(ch.ssrc);
            for (int i = 0; i < 160; ++i) packet[12 + i] = linearToMulaw(ch.rtpPartial[static_cast<size_t>(i)]);
            sendto(ch.rtpSock, packet, sizeof(packet), 0, reinterpret_cast<sockaddr*>(&ch.rtpPeer), sizeof(ch.rtpPeer));
            ch.rtpPartial.erase(ch.rtpPartial.begin(), ch.rtpPartial.begin() + 160);
            ++ch.seq;
            ch.ts += 160;
        }
    }

    void onRtp(Channel& ch) {
        uint8_t packet[512];
        sockaddr_in from{};
        socklen_t fromLen = sizeof(from);
        int n = static_cast<int>(recvfrom(ch.rtpSock, packet, sizeof(packet), 0, reinterpret_cast<sockaddr*>(&from), &fromLen));
        if (n < 12) return;
        ch.rtpPeer = from;
        ch.rtpPeerKnown = true;
        const int pt = packet[1] & 0x7f;
        int header = 12 + (packet[0] & 0x0f) * 4;
        if (packet[0] & 0x10) {
            if (header + 4 > n) return;
            int extLen = (packet[header + 2] << 8 | packet[header + 3]) * 4;
            header += 4 + extLen;
        }
        if (header >= n) return;
        if (pt == 101 && n >= header + 2) {
            int event = packet[header];
            bool end = (packet[header + 1] & 0x80) != 0;
            static const char* kDigits = "0123456789*#ABCD";
            if (end && event >= 0 && event < 16 && event != ch.lastDtmf) {
                ch.lastDtmf = event;
                emit("dtmf|" + std::to_string(ch.id) + "|" + std::string(1, kDigits[event]));
            }
            if (!end) ch.lastDtmf = -1;
            return;
        }
        if (pt != 0) return;
        int samples = std::min(320, n - header);
        int16_t pcm[320];
        for (int i = 0; i < samples; ++i) pcm[i] = mulawToLinear(packet[header + i]);
        pushSamples(ch.fromPeer, pcm, samples);
    }

    std::string response(const SipMsg& req, int code, const std::string& reason, const std::string& extra, const std::string& body, const std::string& toOverride) {
        std::ostringstream out;
        out << "SIP/2.0 " << code << " " << reason << "\r\n";
        if (!hdr(req, "via").empty()) out << "Via: " << hdr(req, "via") << "\r\n";
        if (!hdr(req, "from").empty()) out << "From: " << hdr(req, "from") << "\r\n";
        std::string to = toOverride.empty() ? hdr(req, "to") : toOverride;
        if (!to.empty()) out << "To: " << to << "\r\n";
        if (!hdr(req, "call-id").empty()) out << "Call-ID: " << hdr(req, "call-id") << "\r\n";
        if (!hdr(req, "cseq").empty()) out << "CSeq: " << hdr(req, "cseq") << "\r\n";
        out << extra;
        out << "Content-Length: " << body.size() << "\r\n\r\n" << body;
        return out.str();
    }

    bool checkDigest(const Extension& ext, const std::string& method, const std::string& authHeader) {
        auto fields = parseAuth(authHeader);
        if (fields["username"] != ext.user) return false;
        if (std::find(nonces.begin(), nonces.end(), fields["nonce"]) == nonces.end()) return false;
        std::string ha1 = md5Hex(ext.user + ":" + fields["realm"] + ":" + ext.password);
        std::string ha2 = md5Hex(method + ":" + fields["uri"]);
        std::string expect = fields.count("qop") && !fields["qop"].empty()
            ? md5Hex(ha1 + ":" + fields["nonce"] + ":" + fields["nc"] + ":" + fields["cnonce"] + ":" + fields["qop"] + ":" + ha2)
            : md5Hex(ha1 + ":" + fields["nonce"] + ":" + ha2);
        return lowerCopy(expect) == lowerCopy(fields["response"]);
    }

    void challenge(const SipMsg& req, const sockaddr_in& src) {
        std::string nonce = hexRandom(8);
        nonces.push_back(nonce);
        while (nonces.size() > 8) nonces.pop_front();
        std::string extra = "WWW-Authenticate: Digest realm=\"openstudio\", nonce=\"" + nonce + "\", algorithm=MD5\r\n";
        sendTo(src, response(req, 401, "Unauthorized", extra, "", ""));
    }

    void onRegister(const SipMsg& req, const sockaddr_in& src) {
        std::string user = sipUser(hdr(req, "to"));
        if (user.empty()) user = sipUser(hdr(req, "from"));
        auto it = extensions.find(user);
        if (it == extensions.end()) {
            sendTo(src, response(req, 403, "Forbidden", "", "", ""));
            return;
        }
        auto auth = hdr(req, "authorization");
        if (auth.empty() || !checkDigest(it->second, "REGISTER", auth)) {
            challenge(req, src);
            return;
        }
        char host[64];
        inet_ntop(AF_INET, &src.sin_addr, host, sizeof(host));
        it->second.registered = true;
        it->second.contactHost = host;
        it->second.contactPort = ntohs(src.sin_port);
        int expires = 300;
        if (!hdr(req, "expires").empty()) expires = std::max(30, std::atoi(hdr(req, "expires").c_str()));
        it->second.expires = std::chrono::steady_clock::now() + std::chrono::seconds(expires);
        std::string extra = "Contact: " + hdr(req, "contact") + "\r\nExpires: " + std::to_string(expires) + "\r\n";
        sendTo(src, response(req, 200, "OK", extra, "", ""));
        emit("registered|" + user);
        LOGI("registered %s from %s:%d", user.c_str(), host, it->second.contactPort);
    }

    void onInvite(const SipMsg& req, const sockaddr_in& src) {
        std::string user = sipUser(hdr(req, "from"));
        auto it = extensions.find(user);
        if (it == extensions.end()) {
            sendTo(src, response(req, 403, "Forbidden", "", "", ""));
            return;
        }
        auto auth = hdr(req, "authorization");
        if (auth.empty() || !checkDigest(it->second, "INVITE", auth)) {
            challenge(req, src);
            return;
        }
        Channel ch;
        ch.id = nextId++;
        ch.kind = "sip";
        ch.tag = user;
        ch.outbound = false;
        ch.callId = hdr(req, "call-id");
        ch.localTag = "os" + hexRandom(4);
        ch.remoteTag = tagOf(hdr(req, "from"));
        ch.localUri = "sip:openstudio@" + localIp;
        ch.remoteUri = "sip:" + user + "@" + localIp;
        ch.sipPeer = src;
        ch.sipPeerKnown = true;
        char host[64];
        inet_ntop(AF_INET, &src.sin_addr, host, sizeof(host));
        ch.remoteTarget = "sip:" + user + "@" + host + ":" + std::to_string(ntohs(src.sin_port));
        openRtp(ch);
        std::string ip;
        int port = 0;
        if (sdpAudio(req.body, ip, port)) {
            ch.rtpPeer.sin_family = AF_INET;
            ch.rtpPeer.sin_port = htons(static_cast<uint16_t>(port));
            inet_pton(AF_INET, ip.c_str(), &ch.rtpPeer.sin_addr);
            ch.rtpPeerKnown = true;
        }
        std::string to = hdr(req, "to");
        if (to.find("tag=") == std::string::npos) to += ";tag=" + ch.localTag;
        std::ostringstream extra;
        extra << "Contact: <sip:openstudio@" << localIp << ":" << sipPort << ">\r\n";
        extra << "Content-Type: application/sdp\r\n";
        std::string body = sdpFor(ch);
        sendTo(src, response(req, 100, "Trying", "", "", ""));
        sendTo(src, response(req, 200, "OK", extra.str(), body, to));
        channels.push_back(std::move(ch));
        emit("sip-progress|" + std::to_string(channels.back().id) + "|" + user);
    }

    void onAck(const SipMsg& req) {
        auto* ch = findByCallId(hdr(req, "call-id"));
        if (!ch || ch->outbound || ch->confirmed) return;
        ch->confirmed = true;
        emit("sip-up|" + std::to_string(ch->id) + "|" + ch->tag);
    }

    void onBye(const SipMsg& req, const sockaddr_in& src) {
        auto* ch = findByCallId(hdr(req, "call-id"));
        sendTo(src, response(req, 200, "OK", "", "", ""));
        if (!ch) return;
        int id = ch->id;
        closeChannel(*ch, false);
        emit("sip-down|" + std::to_string(id));
    }

    void onResponse(const SipMsg& msg, const sockaddr_in& src) {
        auto* ch = findByCallId(hdr(msg, "call-id"));
        if (!ch || !ch->outbound) return;
        ch->sipPeer = src;
        ch->sipPeerKnown = true;
        if (msg.status == 401 || msg.status == 407) {
            auto key = msg.status == 401 ? "www-authenticate" : "proxy-authenticate";
            sendOutboundInvite(*ch, hdr(msg, key));
            return;
        }
        if (msg.status > 100 && msg.status < 200) {
            emit("sip-progress|" + std::to_string(ch->id) + "|" + ch->tag);
            return;
        }
        if (msg.status >= 200 && msg.status < 300) {
            std::string ip;
            int port = 0;
            if (sdpAudio(msg.body, ip, port)) {
                ch->rtpPeer.sin_family = AF_INET;
                ch->rtpPeer.sin_port = htons(static_cast<uint16_t>(port));
                inet_pton(AF_INET, ip.c_str(), &ch->rtpPeer.sin_addr);
                ch->rtpPeerKnown = true;
            }
            ch->remoteTag = tagOf(hdr(msg, "to"));
            std::ostringstream ack;
            ack << "ACK " << ch->remoteTarget << " SIP/2.0\r\n"
                << "Via: SIP/2.0/UDP " << localIp << ":" << sipPort << ";branch=z9hG4bK" << hexRandom(6) << ";rport\r\n"
                << "From: <" << ch->localUri << ">;tag=" << ch->localTag << "\r\n"
                << "To: <" << ch->remoteUri << ">;tag=" << ch->remoteTag << "\r\n"
                << "Call-ID: " << ch->callId << "\r\n"
                << "CSeq: " << ch->cseq << " ACK\r\n"
                << "Content-Length: 0\r\n\r\n";
            sendTo(src, ack.str());
            if (!ch->confirmed) {
                ch->confirmed = true;
                emit("sip-up|" + std::to_string(ch->id) + "|" + ch->tag);
            }
            return;
        }
        if (msg.status >= 300) {
            int id = ch->id;
            closeChannel(*ch, false);
            emit("sip-down|" + std::to_string(id));
        }
    }

    void sendOutboundInvite(Channel& ch, const std::string& challenge) {
        auto it = extensions.find(ch.tag);
        if (it == extensions.end() || !it->second.registered) {
            int id = ch.id;
            closeChannel(ch, false);
            emit("sip-down|" + std::to_string(id));
            return;
        }
        if (ch.callId.empty()) {
            ch.callId = hexRandom(10) + "@openstudio";
            ch.localTag = hexRandom(4);
            ch.cseq = 1;
        } else {
            ++ch.cseq;
        }
        ch.localUri = "sip:openstudio@" + localIp;
        ch.remoteUri = "sip:" + ch.tag + "@" + localIp;
        ch.remoteTarget = "sip:" + ch.tag + "@" + it->second.contactHost + ":" + std::to_string(it->second.contactPort);
        sockaddr_in dest{};
        dest.sin_family = AF_INET;
        dest.sin_port = htons(static_cast<uint16_t>(it->second.contactPort));
        inet_pton(AF_INET, it->second.contactHost.c_str(), &dest.sin_addr);
        std::string body = sdpFor(ch);
        std::ostringstream msg;
        msg << "INVITE " << ch.remoteTarget << " SIP/2.0\r\n"
            << "Via: SIP/2.0/UDP " << localIp << ":" << sipPort << ";branch=z9hG4bK" << hexRandom(6) << ";rport\r\n"
            << "Max-Forwards: 70\r\n"
            << "From: <" << ch.localUri << ">;tag=" << ch.localTag << "\r\n"
            << "To: <" << ch.remoteUri << ">\r\n"
            << "Call-ID: " << ch.callId << "\r\n"
            << "CSeq: " << ch.cseq << " INVITE\r\n"
            << "Contact: <sip:openstudio@" << localIp << ":" << sipPort << ">\r\n";
        if (!challenge.empty()) {
            auto fields = parseAuth(challenge);
            std::string realm = fields.count("realm") ? fields["realm"] : "openstudio";
            std::string nonce = fields["nonce"];
            std::string uri = ch.remoteTarget;
            std::string user = it->second.user;
            std::string ha1 = md5Hex(user + ":" + realm + ":" + it->second.password);
            std::string ha2 = md5Hex("INVITE:" + uri);
            std::string digest = md5Hex(ha1 + ":" + nonce + ":" + ha2);
            bool proxy = challenge.find("proxy") != std::string::npos;
            msg << (proxy ? "Proxy-Authorization: " : "Authorization: ")
                << "Digest username=\"" << user << "\", realm=\"" << realm
                << "\", nonce=\"" << nonce << "\", uri=\"" << uri << "\", response=\"" << digest
                << "\", algorithm=MD5\r\n";
        }
        msg << "Content-Type: application/sdp\r\n"
            << "Content-Length: " << body.size() << "\r\n\r\n"
            << body;
        sendTo(dest, msg.str());
    }

    void sendBye(Channel& ch) {
        if (!ch.confirmed || ch.kind != "sip" || !ch.sipPeerKnown) return;
        ++ch.cseq;
        std::string target = ch.remoteTarget.empty() ? ch.remoteUri : ch.remoteTarget;
        std::ostringstream msg;
        msg << "BYE " << target << " SIP/2.0\r\n"
            << "Via: SIP/2.0/UDP " << localIp << ":" << sipPort << ";branch=z9hG4bK" << hexRandom(6) << "\r\n"
            << "From: <" << ch.localUri << ">;tag=" << ch.localTag << "\r\n"
            << "To: <" << ch.remoteUri << ">;tag=" << ch.remoteTag << "\r\n"
            << "Call-ID: " << ch.callId << "\r\n"
            << "CSeq: " << ch.cseq << " BYE\r\n"
            << "Content-Length: 0\r\n\r\n";
        sendTo(ch.sipPeer, msg.str());
    }

    // Media queued for one bridge must never be replayed into a later bridge.
    void resetMedia(Channel& ch) {
        ch.fromPeer.clear();
        ch.inject.clear();
        ch.rtpPartial.clear();
    }

    void detachBridge(Channel& ch) {
        if (ch.bridgeTo > 0) {
            if (auto* peer = find(ch.bridgeTo)) {
                peer->bridgeTo = -1;
                resetMedia(*peer);
            }
        }
        ch.bridgeTo = -1;
        resetMedia(ch);
    }

    void closeChannel(Channel& ch, bool sendByeNow) {
        if (sendByeNow) sendBye(ch);
        detachBridge(ch);
        if (ch.rtpSock >= 0) {
            close(ch.rtpSock);
            ch.rtpSock = -1;
        }
        ch.alive = false;
    }

    void handleSip(const std::string& raw, const sockaddr_in& src) {
        SipMsg msg = parseSip(raw);
        if (!msg.method.empty()) {
            if (msg.method == "REGISTER") onRegister(msg, src);
            else if (msg.method == "INVITE") onInvite(msg, src);
            else if (msg.method == "ACK") onAck(msg);
            else if (msg.method == "BYE" || msg.method == "CANCEL") onBye(msg, src);
            else if (msg.method == "OPTIONS") sendTo(src, response(msg, 200, "OK", "Allow: INVITE, ACK, BYE, CANCEL, OPTIONS, REGISTER\r\n", "", ""));
            else sendTo(src, response(msg, 405, "Method Not Allowed", "", "", ""));
        } else if (msg.status > 0) {
            onResponse(msg, src);
        }
    }

    void loop() {
        while (running) {
            fd_set rfds;
            FD_ZERO(&rfds);
            int maxfd = -1;
            int sip = -1;
            std::vector<std::pair<int, int>> rtp;
            {
                std::lock_guard<std::mutex> lock(mu);
                sip = sipSock;
                if (sip >= 0) {
                    FD_SET(sip, &rfds);
                    maxfd = sip;
                }
                for (auto& ch : channels) {
                    if (ch.alive && ch.rtpSock >= 0) {
                        FD_SET(ch.rtpSock, &rfds);
                        rtp.emplace_back(ch.rtpSock, ch.id);
                        if (ch.rtpSock > maxfd) maxfd = ch.rtpSock;
                    }
                }
                auto now = std::chrono::steady_clock::now();
                for (auto& item : extensions) {
                    if (item.second.registered && item.second.expires < now) {
                        item.second.registered = false;
                        emit("unregistered|" + item.first);
                    }
                }
            }
            if (maxfd < 0) {
                std::this_thread::sleep_for(std::chrono::milliseconds(50));
                continue;
            }
            timeval tv{};
            tv.tv_usec = 100000;
            int rc = select(maxfd + 1, &rfds, nullptr, nullptr, &tv);
            if (rc <= 0) continue;
            if (sip >= 0 && FD_ISSET(sip, &rfds)) {
                char buf[8192];
                sockaddr_in src{};
                socklen_t sl = sizeof(src);
                int n = static_cast<int>(recvfrom(sip, buf, sizeof(buf) - 1, 0, reinterpret_cast<sockaddr*>(&src), &sl));
                if (n > 0) {
                    std::lock_guard<std::mutex> lock(mu);
                    handleSip(std::string(buf, static_cast<size_t>(n)), src);
                }
            }
            for (auto& item : rtp) {
                if (!FD_ISSET(item.first, &rfds)) continue;
                std::lock_guard<std::mutex> lock(mu);
                for (auto& ch : channels) {
                    if (ch.id == item.second && ch.rtpSock == item.first) onRtp(ch);
                }
            }
        }
    }
};

PbxCore& PbxCore::instance() {
    static PbxCore core;
    return core;
}

int PbxCore::start(int port) {
    stop();
    impl = new Impl();
    int fd = bindUdp(port);
    if (fd < 0) fd = bindUdp(0);
    if (fd < 0) {
        impl->error = "SIP bind failed";
        delete impl;
        impl = nullptr;
        return -1;
    }
    sockaddr_in bound{};
    socklen_t len = sizeof(bound);
    getsockname(fd, reinterpret_cast<sockaddr*>(&bound), &len);
    impl->sipSock = fd;
    impl->sipPort = ntohs(bound.sin_port);
    impl->localIp = "127.0.0.1";
    impl->running = true;
    impl->worker = std::thread([this] { impl->loop(); });
    LOGI("PBX listening on %s:%d", impl->localIp.c_str(), impl->sipPort);
    return impl->sipPort;
}

void PbxCore::stop() {
    if (!impl) return;
    impl->running = false;
    if (impl->worker.joinable()) impl->worker.join();
    if (impl->sipSock >= 0) close(impl->sipSock);
    for (auto& ch : impl->channels) {
        if (ch.rtpSock >= 0) close(ch.rtpSock);
    }
    delete impl;
    impl = nullptr;
}

int PbxCore::upsertExtension(const std::string& user, const std::string& password, const std::string& display) {
    if (!impl) return -1;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto& ext = impl->extensions[user];
    ext.user = user;
    ext.password = password;
    ext.display = display;
    return 0;
}

bool PbxCore::extensionRegistered(const std::string& user) {
    if (!impl) return false;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto it = impl->extensions.find(user);
    return it != impl->extensions.end() && it->second.registered;
}

int PbxCore::openCellular(const std::string& tag) {
    if (!impl) return -1;
    std::lock_guard<std::mutex> lock(impl->mu);
    Impl::Channel ch;
    ch.id = impl->nextId++;
    ch.kind = "cellular";
    ch.tag = tag;
    impl->channels.push_back(std::move(ch));
    impl->emit("cellular|" + std::to_string(impl->channels.back().id) + "|" + tag);
    return impl->channels.back().id;
}

int PbxCore::inviteExtension(const std::string& user) {
    if (!impl) return -1;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto it = impl->extensions.find(user);
    if (it == impl->extensions.end() || !it->second.registered) return -1;
    Impl::Channel ch;
    ch.id = impl->nextId++;
    ch.kind = "sip";
    ch.tag = user;
    ch.outbound = true;
    impl->openRtp(ch);
    if (ch.rtpPort == 0) return -1;
    impl->channels.push_back(std::move(ch));
    auto* stored = impl->find(impl->channels.back().id);
    if (!stored) return -1;
    impl->sendOutboundInvite(*stored, "");
    return stored->id;
}

int PbxCore::bridge(int a, int b) {
    if (!impl) return -1;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto* ca = impl->find(a);
    auto* cb = impl->find(b);
    if (!ca || !cb || a == b) return -1;
    if (ca->bridgeTo == b && cb->bridgeTo == a) return 0;
    impl->detachBridge(*ca);
    impl->detachBridge(*cb);
    ca->bridgeTo = b;
    cb->bridgeTo = a;
    return 0;
}

void PbxCore::unbridge(int channel) {
    if (!impl) return;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto* ch = impl->find(channel);
    if (!ch) return;
    impl->detachBridge(*ch);
}

void PbxCore::hangup(int channel) {
    if (!impl) return;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto* ch = impl->find(channel);
    if (!ch) return;
    int id = ch->id;
    bool sip = ch->kind == "sip";
    impl->closeChannel(*ch, true);
    if (sip) impl->emit("sip-down|" + std::to_string(id));
}

int PbxCore::pushDownlink(int channel, const int16_t* pcm, int count) {
    if (!impl || !pcm || count <= 0) return 0;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto* ch = impl->find(channel);
    if (!ch) return -1;
    if (ch->bridgeTo > 0) {
        if (auto* peer = impl->find(ch->bridgeTo)) {
            if (peer->kind == "sip") impl->sendRtp(*peer, pcm, count);
            else pushSamples(ch->fromPeer, pcm, count);
        }
    }
    return count;
}

int PbxCore::injectUplink(int channel, const int16_t* pcm, int count) {
    if (!impl || !pcm || count <= 0) return 0;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto* ch = impl->find(channel);
    if (!ch) return -1;
    // Injection addresses this channel, not its bridged partner.
    if (ch->kind == "sip") impl->sendRtp(*ch, pcm, count);
    else pushSamples(ch->inject, pcm, count);
    return count;
}

int PbxCore::pullUplink(int channel, int16_t* dst, int count) {
    if (!impl || !dst || count <= 0) return 0;
    std::lock_guard<std::mutex> lock(impl->mu);
    auto* ch = impl->find(channel);
    if (!ch) return -1;
    std::vector<int16_t> injected(static_cast<size_t>(count));
    std::vector<int16_t> peer(static_cast<size_t>(count));
    int nInject = popSamples(ch->inject, injected.data(), count);
    int nPeer = 0;
    if (ch->bridgeTo > 0) {
        if (auto* other = impl->find(ch->bridgeTo)) nPeer = popSamples(other->fromPeer, peer.data(), count);
    }
    int n = std::max(nInject, nPeer);
    for (int i = 0; i < n; ++i) {
        int16_t a = i < nInject ? injected[static_cast<size_t>(i)] : 0;
        int16_t b = i < nPeer ? peer[static_cast<size_t>(i)] : 0;
        dst[i] = (nInject > 0 && nPeer > 0) ? mixSample(a, b) : (nInject > 0 ? a : b);
    }
    return n;
}

std::string PbxCore::pollEvent() {
    if (!impl) return {};
    std::lock_guard<std::mutex> lock(impl->mu);
    if (impl->events.empty()) return {};
    std::string event = impl->events.front();
    impl->events.pop_front();
    return event;
}

std::string PbxCore::lastError() const {
    if (!impl) return "PBX stopped";
    std::lock_guard<std::mutex> lock(impl->mu);
    return impl->error;
}
