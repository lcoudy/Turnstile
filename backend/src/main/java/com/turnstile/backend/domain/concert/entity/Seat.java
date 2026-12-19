package com.turnstile.backend.domain.concert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.turnstile.backend.global.common.BaseTimeEntity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@TableName("seat")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Seat extends BaseTimeEntity {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("schedule_id")
    private Long scheduleId;

    @TableField("seat_no")
    private Integer seatNo;

    @TableField("price")
    private Long price;

    @TableField("status")
    private SeatStatus status;

    @TableField("hold_user_id")
    private Long holdUserId;

    @TableField("hold_expires_at")
    private LocalDateTime holdExpiresAt;
}
