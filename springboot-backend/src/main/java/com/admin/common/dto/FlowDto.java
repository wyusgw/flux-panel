package com.admin.common.dto;


import lombok.Data;
import lombok.ToString;

@Data
public class FlowDto {
    // 转发id_类型
    private String n;

    // 上传流量
    private Long u;

    // 下载流量
    private Long d;

    private String streamId;

    private Long sequence;

    private Long sampledAtMs;

    private Long sampleStartMs;

    @ToString.Exclude
    private String trafficSamples;
}
