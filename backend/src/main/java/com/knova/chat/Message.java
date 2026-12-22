package com.knova.chat;
import com.baomidou.mybatisplus.annotation.*;
import java.time.OffsetDateTime;
@TableName(value = "messages", autoResultMap = true)
public class Message {
    @TableId(type=IdType.AUTO) private Long id;
    private Long conversationId; private String role; private String content;
    @TableField(typeHandler=com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class)
    private Object citations;
    private OffsetDateTime createdAt;
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public Long getConversationId(){return conversationId;} public void setConversationId(Long v){conversationId=v;}
    public String getRole(){return role;} public void setRole(String v){role=v;}
    public String getContent(){return content;} public void setContent(String v){content=v;}
    public Object getCitations(){return citations;} public void setCitations(Object v){citations=v;}
    public OffsetDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(OffsetDateTime v){createdAt=v;}
}
