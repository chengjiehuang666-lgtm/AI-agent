package com.knova.chat;
import com.baomidou.mybatisplus.annotation.*;
import java.time.OffsetDateTime;
@TableName("conversations")
public class Conversation {
    @TableId(type=IdType.AUTO) private Long id;
    private Long userId; private String title;
    private OffsetDateTime createdAt; private OffsetDateTime updatedAt;
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
    public String getTitle(){return title;} public void setTitle(String v){title=v;}
    public OffsetDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(OffsetDateTime v){createdAt=v;}
    public OffsetDateTime getUpdatedAt(){return updatedAt;} public void setUpdatedAt(OffsetDateTime v){updatedAt=v;}
}
