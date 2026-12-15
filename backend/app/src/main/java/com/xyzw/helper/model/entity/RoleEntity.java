package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.util.UUID;

@Data
@Table("user_roles")
public class RoleEntity {
    @Id
    private UUID id;
    private String name;
}
