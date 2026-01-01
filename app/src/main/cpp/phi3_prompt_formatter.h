#ifndef PHI3_PROMPT_FORMATTER_H
#define PHI3_PROMPT_FORMATTER_H

#include <string>
#include <vector>

namespace phi3 {

enum class Role {
    SYSTEM,
    USER,
    ASSISTANT
};

struct ChatMessage {
    Role role;
    std::string content;
    
    ChatMessage(Role r, const std::string& c) : role(r), content(c) {}
};

class PromptFormatter {
public:
    static std::string format_message(const ChatMessage& msg);
    static std::string format_conversation(const std::vector<ChatMessage>& messages);
    static std::string create_prompt(const std::string& system_prompt, const std::string& user_message);
};

} // namespace phi3

#endif // PHI3_PROMPT_FORMATTER_H
