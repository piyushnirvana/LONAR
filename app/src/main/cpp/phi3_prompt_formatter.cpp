#include "phi3_prompt_formatter.h"

namespace phi3 {

// Qwen/ChatML format tokens
static const char *IM_START = "<|im_start|>";
static const char *IM_END = "<|im_end|>\n";

std::string PromptFormatter::format_message(const ChatMessage& msg) {
    std::string formatted;
    std::string role_str;

    switch (msg.role) {
        case Role::SYSTEM:
            role_str = "system";
            break;
        case Role::USER:
            role_str = "user";
            break;
        case Role::ASSISTANT:
            role_str = "assistant";
            break;
    }
    
    // ChatML format: <|im_start|>role\ncontent<|im_end|>
    formatted = IM_START;
    formatted += role_str;
    formatted += "\n";
    formatted += msg.content;
    formatted += IM_END;

    return formatted;
}

std::string PromptFormatter::format_conversation(const std::vector<ChatMessage>& messages) {
    std::string conversation;

    for (const auto& msg : messages) {
        conversation += format_message(msg);
    }

    // Add assistant start token for the model to continue
    conversation += IM_START;
    conversation += "assistant\n";

    return conversation;
}

std::string PromptFormatter::create_prompt(const std::string& system_prompt,
                                           const std::string& user_message) {
    std::vector<ChatMessage> messages;

    if (!system_prompt.empty()) {
        messages.emplace_back(Role::SYSTEM, system_prompt);
    }

    messages.emplace_back(Role::USER, user_message);

    return format_conversation(messages);
}

}