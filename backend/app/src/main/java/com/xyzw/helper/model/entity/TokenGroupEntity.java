package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.util.UUID;

@Data
@Table("token_groups")
public class TokenGroupEntity {
    @Id
    private UUID id;
    private UUID userId;
    private String name;
}
