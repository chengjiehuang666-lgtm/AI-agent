package com.knova.chat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.auth.User;
import com.knova.auth.UserMapper;
import com.knova.common.ApiResponse;
import com.knova.common.BizException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 会话与消息查询：普通用户只能看自己的会话。 */
@RestController
@RequestMapping("/api/conversations")
public class ConversationController {
    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final UserMapper userMapper;

    public ConversationController(ConversationMapper conversationMapper, MessageMapper messageMapper,
                                  UserMapper userMapper) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.userMapper = userMapper;
    }

    @GetMapping
    public ApiResponse<List<Conversation>> list(Authentication auth) {
        User user = currentUser(auth);
        return ApiResponse.ok(conversationMapper.selectList(
                new LambdaQueryWrapper<Conversation>()
                        .eq(Conversation::getUserId, user.getId())
                        .orderByDesc(Conversation::getUpdatedAt)));
    }

    @GetMapping("/{id}/messages")
    public ApiResponse<List<Message>> messages(@PathVariable Long id, Authentication auth) {
        User user = currentUser(auth);
        Conversation c = conversationMapper.selectById(id);
        if (c == null || !c.getUserId().equals(user.getId())) {
            throw new BizException(404, "会话不存在");
        }
        return ApiResponse.ok(messageMapper.selectList(
                new LambdaQueryWrapper<Message>()
                        .eq(Message::getConversationId, id)
                        .orderByAsc(Message::getCreatedAt)));
    }

    private User currentUser(Authentication auth) {
        return userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getUsername, auth.getName()));
    }
}
