#pragma once
#include <cstdint>
#include <string>

class PbxCore {
public:
    static PbxCore& instance();

    int start(int port);
    void stop();
    int upsertExtension(const std::string& user, const std::string& password, const std::string& display);
    bool extensionRegistered(const std::string& user);
    int openCellular(const std::string& tag);
    int inviteExtension(const std::string& user);
    int bridge(int a, int b);
    void unbridge(int channel);
    void hangup(int channel);
    int pushDownlink(int channel, const int16_t* pcm, int count);
    int injectUplink(int channel, const int16_t* pcm, int count);
    int pullUplink(int channel, int16_t* dst, int count);
    std::string pollEvent();
    std::string lastError() const;

private:
    PbxCore() = default;
    struct Impl;
    Impl* impl = nullptr;
};
