package com.govmesh.service;

import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;

@Service
public class ResourceBudgetService {
    public static final int OUTPUT_LIMIT=512;
    public int remainingMillis(long deadline){return (int)Math.max(0,deadline-System.currentTimeMillis());}
    public int estimateReservation(String prompt){return prompt.getBytes(StandardCharsets.UTF_8).length+800+OUTPUT_LIMIT;}
    public boolean canReserve(int budget,int consumed,int reserve){return consumed<=budget&&reserve<=budget-consumed;}
    public int reconcile(int consumed,Integer actual,int reserved){return consumed+(actual==null?reserved:actual);}
}
