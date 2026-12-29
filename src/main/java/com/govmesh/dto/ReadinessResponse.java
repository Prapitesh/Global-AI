package com.govmesh.dto;

public record ReadinessResponse(String status,String database,Integer pending,Integer active,
                                int capacity,boolean workerEnabled){}
