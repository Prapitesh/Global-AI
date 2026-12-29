package com.govmesh.routing;

import com.govmesh.dto.TaskRequest;
import com.govmesh.enums.TaskContract;
import com.govmesh.provider.ModelGateway;
import com.govmesh.repository.WorkflowRepository;
import com.govmesh.service.ResourceBudgetService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class ModelRouter {
    private final WorkflowRepository repo;
    private final PricingCatalog pricing;
    public ModelRouter(WorkflowRepository repo){this(repo,null);}
    @Autowired public ModelRouter(WorkflowRepository repo,PricingCatalog pricing){this.repo=repo;this.pricing=pricing;}
    public record Decision(ModelGateway.Model model,String detail){}
    public Optional<Decision> select(List<ModelGateway.Model> candidates,TaskRequest r,String previous){
        var eligible=candidates.stream().filter(m->m.enabled()&&(!r.privacyMode().equals("OFFLINE")||m.local())).toList();
        if(eligible.isEmpty()) return Optional.empty();
        Map<String,Score> scores=new HashMap<>();
        Map<String,PricingCatalog.Estimate> estimates=new HashMap<>();
        if(pricing!=null){
            int inputTokens=(TaskContract.require(r.taskType()).systemPrompt().length()+r.prompt().length()+3)/4;
            eligible.forEach(m->estimates.put(m.id(),pricing.estimate(m.id(),inputTokens,ResourceBudgetService.OUTPUT_LIMIT)));
        }
        boolean comparableCosts=eligible.stream().allMatch(m->estimates.get(m.id())!=null);
        double minimumCost=comparableCosts?eligible.stream().map(m->estimates.get(m.id()).usd()).mapToDouble(java.math.BigDecimal::doubleValue).min().orElse(0):0;
        double maximumCost=comparableCosts?eligible.stream().map(m->estimates.get(m.id()).usd()).mapToDouble(java.math.BigDecimal::doubleValue).max().orElse(0):0;
        eligible.forEach(m -> scores.put(m.id(),score(m,r,economy(estimates.get(m.id()),comparableCosts,minimumCost,maximumCost))));
        var rank=new ArrayList<>(eligible);
        rank.sort(Comparator.comparingDouble((ModelGateway.Model m)->scores.get(m.id()).total()).reversed().thenComparing(ModelGateway.Model::id));
        var selected=rank.stream().filter(m->!m.id().equals(previous)).findFirst().orElse(rank.getFirst());
        var details=new ArrayList<String>();
        for(var model:rank){
            var value=scores.get(model.id());
            var profile=repo.profile(model.id(),r.difficulty());
            details.add(String.format(Locale.ROOT,
                    "%s=%.3f [Q=%.3f S=%.3f E=%.3f R=%.3f samples=%d calls=%d completed=%d%s]",
                    model.id(),value.total(),value.quality(),value.speed(),value.economy(),value.reliability(),
                    profile.samples(),profile.calls(),profile.completed(),
                    estimates.get(model.id())==null?" cost=unknown":" estimated_cost_usd="+estimates.get(model.id()).usd()+" pricing_as_of="+estimates.get(model.id()).asOf()));
        }
        for(var model:candidates){
            if(!model.enabled())details.add(model.id()+" excluded=unavailable");
            else if("OFFLINE".equals(r.privacyMode())&&!model.local())details.add(model.id()+" excluded=offline privacy");
        }
        boolean previousEligible=previous!=null&&eligible.stream().anyMatch(model->model.id().equals(previous));
        String selectionReason=previousEligible&&!selected.id().equals(previous)
                ?"; previous eligible model excluded for recovery diversity"
                :"; selected highest-ranked eligible model; ties break by stable model ID";
        details.add("preference="+r.preference()+" weights="+weights(r.preference()));
        if(comparableCosts)details.add("cost estimate uses ceil((system+user characters)/4) input tokens and the configured 512-token output cap; it is a routing scenario, not actual observed usage");
        details.add("selected="+selected.id()+selectionReason+(comparableCosts?"; E uses configured scenario cost estimate":"; E is neutral because comparable model prices are unavailable"));
        return Optional.of(new Decision(selected,String.join("; ",details)));
    }
    private static String weights(String preference){
        return switch(preference){
            case "SPEED"->"Q=.25,S=.50,E=.10,R=.15";
            case "ECONOMY"->"Q=.25,S=.10,E=.50,R=.15";
            default->"Q=.60,S=.10,E=.10,R=.20";
        };
    }
    private static double economy(PricingCatalog.Estimate estimate,boolean comparable,double min,double max){
        if(!comparable||estimate==null)return 0.5;
        if(max==min)return 1.0;
        return 1.0-(estimate.usd().doubleValue()-min)/(max-min);
    }
    private record Score(double quality,double speed,double economy,double reliability,double total){}
    private Score score(ModelGateway.Model m,TaskRequest r,double economy){
        var p=repo.profile(m.id(),r.difficulty());
        double q=(p.passed()+1.0)/(p.samples()+2.0);
        double rel=(p.completed()+1.0)/(p.calls()+2.0);
        double completions=p.completed(),avg=completions==0?2500:p.latencyMs()/completions;
        double speed=1/(1+avg/2500);
        double total=switch(r.preference()){
            case "SPEED"->.25*q+.50*speed+.10*economy+.15*rel;
            case "ECONOMY"->.25*q+.10*speed+.50*economy+.15*rel;
            default->.60*q+.10*speed+.10*economy+.20*rel;
        };
        return new Score(q,speed,economy,rel,total);
    }
}
