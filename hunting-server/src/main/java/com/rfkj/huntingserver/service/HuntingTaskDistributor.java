package com.rfkj.huntingserver.service;

import com.rfkj.huntingserver.dto.JobMetaData;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class HuntingTaskDistributor {

    public List<AccountAssignment> distribute(int recruitmentMax, List<JobMetaData> jobMetaData) {
        if (recruitmentMax < 0) {
            throw new IllegalArgumentException("recruitmentMax must not be negative");
        }
        if (recruitmentMax == 0) {
            return List.of();
        }
        if (jobMetaData == null || jobMetaData.isEmpty()) {
            throw new IllegalArgumentException("No channel accounts are available for hunting");
        }

        Map<String, ChannelGroup> channels = groupByChannel(jobMetaData);
        List<ChannelAllocation> allocations = allocateChannels(recruitmentMax, channels.values());
        distributeRemainder(recruitmentMax, allocations);

        List<AccountAssignment> assignments = new ArrayList<>();
        for (ChannelAllocation allocation : allocations) {
            int accountCount = allocation.channel().accounts().size();
            int perAccount = allocation.recruitmentCount() / accountCount;
            int remainder = allocation.recruitmentCount() % accountCount;
            for (int i = 0; i < accountCount; i++) {
                int accountRecruitmentCount = perAccount + (i < remainder ? 1 : 0);
                if (accountRecruitmentCount == 0) {
                    continue;
                }
                JobMetaData account = allocation.channel().accounts().get(i);
                assignments.add(new AccountAssignment(
                        allocation.channel().channelUrl(),
                        account.getAccountNumber(),
                        account.getNodeUrl(),
                        account.getNodeToken(),
                        accountRecruitmentCount));
            }
        }
        return List.copyOf(assignments);
    }

    private static Map<String, ChannelGroup> groupByChannel(List<JobMetaData> jobMetaData) {
        Map<String, ChannelGroup> channels = new LinkedHashMap<>();
        for (JobMetaData job : jobMetaData) {
            if (job == null || job.getChannelUrl() == null || job.getChannelUrl().isBlank()) {
                throw new IllegalArgumentException("Every hunting account must have a channel URL");
            }
            if (job.getAccountNumber() == null || job.getAccountNumber().isBlank()) {
                throw new IllegalArgumentException(
                        "Every hunting account must have an account number: channelUrl=" + job.getChannelUrl());
            }
            if (job.getWeight() == null || job.getWeight() < 0) {
                throw new IllegalArgumentException(
                        "Channel weight must be non-negative: channelUrl=" + job.getChannelUrl());
            }

            ChannelGroup channel = channels.get(job.getChannelUrl());
            if (channel == null) {
                channel = new ChannelGroup(job.getChannelUrl(), job.getWeight());
                channels.put(job.getChannelUrl(), channel);
            } else if (channel.weight() != job.getWeight()) {
                throw new IllegalArgumentException(
                        "Accounts on the same channel have inconsistent weights: channelUrl=" + job.getChannelUrl());
            }
            channel.accounts().add(job);
        }
        return channels;
    }

    private static List<ChannelAllocation> allocateChannels(
            int recruitmentMax, Iterable<ChannelGroup> channels) {
        List<ChannelGroup> channelList = new ArrayList<>();
        channels.forEach(channelList::add);

        long totalWeight = channelList.stream().mapToLong(ChannelGroup::weight).sum();
        boolean useEqualWeights = totalWeight == 0;
        if (useEqualWeights) {
            totalWeight = channelList.size();
        }

        long weightTotal = totalWeight;
        List<ChannelAllocation> allocations = new ArrayList<>(channelList.size());
        for (int i = 0; i < channelList.size(); i++) {
            ChannelGroup channel = channelList.get(i);
            long weight = useEqualWeights ? 1 : channel.weight();
            long weightedRecruitment = (long) recruitmentMax * weight;
            int count = (int) (weightedRecruitment / weightTotal);
            long remainder = weightedRecruitment % weightTotal;
            allocations.add(new ChannelAllocation(channel, count, remainder, i));
        }
        return allocations;
    }

    private static void distributeRemainder(int recruitmentMax, List<ChannelAllocation> allocations) {
        int assigned = allocations.stream().mapToInt(ChannelAllocation::recruitmentCount).sum();
        int remainder = recruitmentMax - assigned;
        List<ChannelAllocation> byLargestRemainder = allocations.stream()
                .sorted(Comparator.comparingLong(ChannelAllocation::remainder).reversed()
                        .thenComparingInt(ChannelAllocation::index))
                .toList();

        for (int i = 0; i < remainder; i++) {
            byLargestRemainder.get(i).addOne();
        }
    }

    public record AccountAssignment(
            String channelUrl,
            String accountNumber,
            String nodeUrl,
            String nodeToken,
            int recruitmentCount) {
    }

    private record ChannelGroup(String channelUrl, int weight, List<JobMetaData> accounts) {
        private ChannelGroup(String channelUrl, int weight) {
            this(channelUrl, weight, new ArrayList<>());
        }
    }

    private static final class ChannelAllocation {
        private final ChannelGroup channel;
        private int recruitmentCount;
        private final long remainder;
        private final int index;

        private ChannelAllocation(
                ChannelGroup channel, int recruitmentCount, long remainder, int index) {
            this.channel = channel;
            this.recruitmentCount = recruitmentCount;
            this.remainder = remainder;
            this.index = index;
        }

        private ChannelGroup channel() {
            return channel;
        }

        private int recruitmentCount() {
            return recruitmentCount;
        }

        private long remainder() {
            return remainder;
        }

        private int index() {
            return index;
        }

        private void addOne() {
            recruitmentCount++;
        }
    }
}
