package com.knova.knowledge;
import com.baomidou.mybatisplus.annotation.*;
import java.time.OffsetDateTime;
@TableName("faqs")
public class Faq {
    @TableId(type=IdType.AUTO) private Long id;
    private Long knowledgeBaseId; private String question; private String answer;
    private Boolean enabled; private OffsetDateTime createdAt; private OffsetDateTime updatedAt;
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public Long getKnowledgeBaseId(){return knowledgeBaseId;} public void setKnowledgeBaseId(Long v){knowledgeBaseId=v;}
    public String getQuestion(){return question;} public void setQuestion(String v){question=v;}
    public String getAnswer(){return answer;} public void setAnswer(String v){answer=v;}
    public Boolean getEnabled(){return enabled;} public void setEnabled(Boolean v){enabled=v;}
    public OffsetDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(OffsetDateTime v){createdAt=v;}
    public OffsetDateTime getUpdatedAt(){return updatedAt;} public void setUpdatedAt(OffsetDateTime v){updatedAt=v;}
}
