import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 链式调用示例：注入集合 -> 过滤 -> 【集合逐元素迭代处理】 -> 汇总
 * 每个步骤都返回 this，最终由 summary() 结束链条。
 */
public class ChainDemo {

    /** 领域对象 */
    static class User {
        final String name;
        final int age;
        final boolean active;

        User(String name, int age, boolean active) {
            this.name = name;
            this.age = age;
            this.active = active;
        }

        boolean isActive() { return active; }
        @Override public String toString() { return name + "(" + age + ")"; }
    }

    /** 链式处理器：内部持有可变状态，每步就地加工后返回 this */
    static class UserProcessor {

        private List<User> users = List.of();               // 当前待处理的集合
        private final List<String> records = new ArrayList<>(); // 迭代产出的结果

        // ① 入口：注入集合
        public UserProcessor from(List<User> source) {
            this.users = List.copyOf(source);               // 防御性拷贝，隔离外部修改
            return this;
        }

        // ② 过滤：仍返回 this，保证链条不断
        public UserProcessor onlyActive() {
            this.users = users.stream().filter(User::isActive).toList();
            return this;
        }

        // ③ 关键步骤：迭代集合并逐元素处理
        public UserProcessor each(Consumer<User> action) {
            for (User u : users) {                          // 遍历集合中的每个元素
                action.accept(u);                           // 交给调用方处理单个元素
                records.add(u.toString());                  // 记录已处理元素
            }
            return this;
        }

        // ④ 终结：产出结果
        public String summary() {
            return "共处理 " + records.size() + " 条 -> " + records;
        }
    }

    public static void main(String[] args) {
        List<User> source = List.of(
                new User("张三", 28, true),
                new User("李四", 35, false),
                new User("王五", 19, true));

        String result = new UserProcessor()
                .from(source)                          // 注入集合
                .onlyActive()                          // 过滤（剩 张三、王五）
                .each(u -> System.out.println("处理中: " + u.name)) // ← 集合迭代步骤
                .summary();                            // 结束链条

        System.out.println(result);
    }
}
