// Host regression tests; no external network traffic.
#include "../../app/src/main/cpp/pbx.cpp"
#include <cassert>
#include <iostream>

int main() {
    auto registration = parseSip("REGISTER sip:127.0.0.1 SIP/2.0\r\nVia: SIP/2.0/UDP 127.0.0.1:5062\r\nTo: <sip:1000@127.0.0.1>\r\nCall-ID: test-registration\r\nCSeq: 1 REGISTER\r\nContent-Length: 0\r\n\r\n");
    assert(registration.method == "REGISTER");
    assert(hdr(registration, "call-id") == "test-registration");
    assert(hdr(registration, "cseq") == "1 REGISTER");
    assert(registration.body.empty());
    std::string sdp = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\nm=audio 8000 RTP/AVP 0\r\n";
    auto invite = parseSip("INVITE sip:1000@127.0.0.1 SIP/2.0\r\nContent-Type: application/sdp\r\nContent-Length: " + std::to_string(sdp.size()) + "\r\n\r\n" + sdp);
    assert(invite.method == "INVITE");
    assert(invite.body == sdp);
    auto response = parseSip("SIP/2.0 200 OK\r\nCSeq: 2 REGISTER\r\nContent-Length: 0\r\n\r\n");
    assert(response.status == 200);
    assert(hdr(response, "cseq") == "2 REGISTER");
    auto& core = PbxCore::instance();
    assert(core.start(0) > 0);
    assert(core.upsertExtension("test", "local-test-password", "Test") == 0);
    assert(!core.extensionRegistered("test"));
    int a = core.openCellular("test-a"), b = core.openCellular("test-b");
    assert(a > 0 && b > 0 && a != b);
    assert(core.bridge(a, b) == 0);
    int16_t pcm[] = {0, 100, -100, 200};
    assert(core.injectUplink(a, pcm, 4) == 4);
    int16_t out[4]{};
    assert(core.pullUplink(a, out, 4) == 4);
    assert(out[1] == 100 && out[2] == -100);
    core.hangup(a);
    core.hangup(b);
    core.stop();
    std::cout << "PBX parser and channel lifecycle tests passed\n";
}
