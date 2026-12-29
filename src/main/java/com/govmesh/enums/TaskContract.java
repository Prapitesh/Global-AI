package com.govmesh.enums;
public enum TaskContract {
    JAVA_SECOND_LARGEST(
        "Return ONLY Java source for public class Candidate with public static int secondLargest(int[] a). Return second largest distinct value; throw IllegalArgumentException if fewer than two distinct values. All int values including Integer.MIN_VALUE are valid. Prefer TreeSet<Integer>; do not use any int sentinel. Do not include markdown or other classes.",
        "Use TreeSet<Integer>, insert every value, throw if size < 2, remove largest using pollLast, return last.",
        "108/108", """
public class Check {
  static void check(int[] a,int expected){String input=java.util.Arrays.toString(a); int actual; try{actual=Candidate.secondLargest(a);}catch(Throwable ex){throw new AssertionError("input="+input+" expected="+expected+" but threw "+ex.getClass().getSimpleName(),ex);} if(actual!=expected) throw new AssertionError("input="+input+" expected="+expected+" actual="+actual);}
  static void invalid(int[] a){try{Candidate.secondLargest(a);}catch(IllegalArgumentException ok){return;}throw new AssertionError("expected IllegalArgumentException");}
  static void generatedCases(){java.util.Random random=new java.util.Random(7319L);for(int i=0;i<100;i++){int[] values=new int[random.nextInt(16)];java.util.TreeSet<Integer> sorted=new java.util.TreeSet<>();for(int j=0;j<values.length;j++){values[j]=random.nextInt(201)-100;sorted.add(values[j]);}if(sorted.size()<2)invalid(values);else{sorted.pollLast();check(values,sorted.last());}}}
  public static void main(String[] a){check(new int[]{4,9,9,2},4);check(new int[]{-4,-2,-9},-4);check(new int[]{Integer.MIN_VALUE,0},Integer.MIN_VALUE);check(new int[]{9,9,4},4);check(new int[]{Integer.MIN_VALUE,Integer.MAX_VALUE,0},0);invalid(new int[]{});invalid(new int[]{7,7});invalid(new int[]{6});generatedCases();System.out.println("PASS 108/108");}
 }
        """),
    JAVA_PALINDROME(
        "Return ONLY public class Candidate with public static boolean isPalindrome(String s). Exact case-sensitive comparison of UTF-16 code units, no normalization; empty string true, null throws IllegalArgumentException.",
        "Use two pointers and compare exact characters; throw IllegalArgumentException for null.",
        "108/108", """
        public class Check {
          static void check(String s,boolean expected){if(Candidate.isPalindrome(s)!=expected)throw new AssertionError("wrong palindrome result");}
          static boolean expected(String s){for(int left=0,right=s.length()-1;left<right;left++,right--)if(s.charAt(left)!=s.charAt(right))return false;return true;}
          static void generatedCases(){java.util.Random random=new java.util.Random(9182L);for(int i=0;i<100;i++){StringBuilder value=new StringBuilder();for(int j=random.nextInt(33);j>0;j--)value.append((char)random.nextInt(65536));String text=value.toString();check(text,expected(text));}}
          public static void main(String[] args){
            check("",true);check("a",true);check("abba",true);check("abcba",true);check("Ab",false);check("Abba",false);check("abca",false);
            boolean rejected=false;try{Candidate.isPalindrome(null);}catch(IllegalArgumentException e){rejected=true;}
            if(!rejected)throw new AssertionError("null not rejected");generatedCases();System.out.println("PASS 108/108");
          }
        }
        """),
    JAVA_ARRAY_SUM(
        "Return ONLY public class Candidate with public static long sum(int[] a). Sum all int elements into a long, empty array returns zero; null throws IllegalArgumentException. Do not overflow using int accumulator.",
        "Use a long accumulator and throw IllegalArgumentException for null input.",
        "108/108", """
        public class Check {
          static void check(int[] a,long expected){if(Candidate.sum(a)!=expected)throw new AssertionError("wrong sum");}
          static void generatedCases(){java.util.Random random=new java.util.Random(4421L);for(int i=0;i<100;i++){int[] values=new int[random.nextInt(65)];long expected=0;for(int j=0;j<values.length;j++){values[j]=random.nextInt();expected+=values[j];}check(values,expected);}}
          public static void main(String[] args){
            check(new int[]{},0);check(new int[]{1,2,3},6);check(new int[]{-1,2,-3},-2);check(new int[]{Integer.MAX_VALUE,Integer.MAX_VALUE},4294967294L);
            check(new int[]{Integer.MIN_VALUE,Integer.MIN_VALUE},-4294967296L);check(new int[]{0},0);check(new int[]{7,7},14);
            boolean rejected=false;try{Candidate.sum(null);}catch(IllegalArgumentException e){rejected=true;}
            if(!rejected)throw new AssertionError("null not rejected");generatedCases();System.out.println("PASS 108/108");
          }
        }
        """),
    JAVA_BALANCED_DELIMITERS(
        "Return ONLY public class Candidate with public static boolean hasBalancedDelimiters(String s). Check properly nested (), [] and {}; ignore every other character. Return false for a mismatched or unclosed delimiter. Null throws IllegalArgumentException.",
        "Scan left to right with a character stack; ignore non-delimiters and reject mismatched closing delimiters.",
        "108/108", """
        public class Check {
          static void check(String value,boolean expected){if(Candidate.hasBalancedDelimiters(value)!=expected)throw new AssertionError("wrong delimiter result for "+value);}
          static boolean expected(String value){char[] stack=new char[value.length()];int size=0;for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c=='('||c=='['||c=='{')stack[size++]=c;else if(c==')'||c==']'||c=='}'){if(size==0)return false;char open=stack[--size];if((c==')'&&open!='(')||(c==']'&&open!='[')||(c=='}'&&open!='{'))return false;}}return size==0;}
          static void generatedCases(){java.util.Random random=new java.util.Random(5081L);String alphabet="()[]{}abc";for(int i=0;i<100;i++){StringBuilder value=new StringBuilder();for(int j=random.nextInt(65);j>0;j--)value.append(alphabet.charAt(random.nextInt(alphabet.length())));String text=value.toString();check(text,expected(text));}}
          public static void main(String[] args){check("",true);check("abc",true);check("([]{})",true);check("a([b]{c})",true);check("(",false);check("([)]",false);check("]",false);boolean rejected=false;try{Candidate.hasBalancedDelimiters(null);}catch(IllegalArgumentException e){rejected=true;}if(!rejected)throw new AssertionError("null not rejected");generatedCases();System.out.println("PASS 108/108");}
        }
        """),
    JAVA_ROTATE_RIGHT(
        "Return ONLY public class Candidate with public static int[] rotateRight(int[] a, int k). Return a new array rotated right by k positions; do not mutate a. Empty arrays are valid; k may exceed the array length. Null arrays and negative k throw IllegalArgumentException.",
        "Normalize k modulo the array length, then copy elements into a new result array without modifying the input.",
        "108/108", """
        public class Check {
          static void check(int[] actual,int[] expected){if(!java.util.Arrays.equals(actual,expected))throw new AssertionError("wrong rotated array: expected="+java.util.Arrays.toString(expected)+" actual="+java.util.Arrays.toString(actual));}
          static int[] expected(int[] input,int k){int[] result=new int[input.length];if(input.length==0)return result;int shift=k%input.length;for(int i=0;i<input.length;i++)result[(i+shift)%input.length]=input[i];return result;}
          static void generatedCases(){java.util.Random random=new java.util.Random(7442L);for(int i=0;i<100;i++){int[] values=new int[random.nextInt(41)];for(int j=0;j<values.length;j++)values[j]=random.nextInt();int k=random.nextInt(1000);int[] original=values.clone();check(Candidate.rotateRight(values,k),expected(original,k));if(!java.util.Arrays.equals(values,original))throw new AssertionError("input array was mutated");}}
          public static void main(String[] args){check(Candidate.rotateRight(new int[]{},0),new int[]{});check(Candidate.rotateRight(new int[]{1},9),new int[]{1});check(Candidate.rotateRight(new int[]{1,2,3,4,5},2),new int[]{4,5,1,2,3});check(Candidate.rotateRight(new int[]{-1,0,Integer.MIN_VALUE},1),new int[]{Integer.MIN_VALUE,-1,0});check(Candidate.rotateRight(new int[]{1,2,3},12),new int[]{1,2,3});check(Candidate.rotateRight(new int[]{1,2},0),new int[]{1,2});boolean nullRejected=false;try{Candidate.rotateRight(null,0);}catch(IllegalArgumentException e){nullRejected=true;}if(!nullRejected)throw new AssertionError("null not rejected");boolean negativeRejected=false;try{Candidate.rotateRight(new int[]{1},-1);}catch(IllegalArgumentException e){negativeRejected=true;}if(!negativeRejected)throw new AssertionError("negative k not rejected");generatedCases();System.out.println("PASS 108/108");}
        }
        """),
    JAVA_RUN_LENGTH_ENCODE(
        "Return ONLY public class Candidate with public static String encodeRuns(String s). Encode each consecutive run of equal UTF-16 char values as that character followed by its decimal run length (for example aaabb becomes a3b2). Empty input returns empty output. Null throws IllegalArgumentException.",
        "Walk the UTF-16 chars once and append each run's character and count.",
        "108/108", """
        public class Check {
          static void check(String value,String expected){String actual=Candidate.encodeRuns(value);if(!expected.equals(actual))throw new AssertionError("input="+value+" expected="+expected+" actual="+actual);}
          static String expected(String value){StringBuilder result=new StringBuilder();for(int i=0;i<value.length();){char current=value.charAt(i);int end=i+1;while(end<value.length()&&value.charAt(end)==current)end++;result.append(current).append(end-i);i=end;}return result.toString();}
          static void generatedCases(){java.util.Random random=new java.util.Random(1297L);String alphabet="ab12 ";for(int i=0;i<100;i++){StringBuilder value=new StringBuilder();for(int j=random.nextInt(65);j>0;j--)value.append(alphabet.charAt(random.nextInt(alphabet.length())));String text=value.toString();check(text,expected(text));}}
          public static void main(String[] args){check("", "");check("aaabb","a3b2");check("abc","a1b1c1");check("111  ","13 2");check("aabbaa","a2b2a2");check("zzzz","z4");String emoji=new String(Character.toChars(0x1F600));check(emoji+emoji,emoji.charAt(0)+"1"+emoji.charAt(1)+"1"+emoji.charAt(0)+"1"+emoji.charAt(1)+"1");boolean rejected=false;try{Candidate.encodeRuns(null);}catch(IllegalArgumentException e){rejected=true;}if(!rejected)throw new AssertionError("null not rejected");generatedCases();System.out.println("PASS 108/108");}
        }
        """);
    private final String systemPrompt,benchmarkPrompt,expected,harness;
    TaskContract(String systemPrompt,String benchmarkPrompt,String expected,String harness){this.systemPrompt=systemPrompt;this.benchmarkPrompt=benchmarkPrompt;this.expected=expected;this.harness=harness;}
    public static TaskContract require(String name){
        for(TaskContract contract:values())if(contract.name().equals(name))return contract;
        throw new IllegalArgumentException("Unsupported taskType");
    }
    public String systemPrompt(){return systemPrompt;}
    public String benchmarkPrompt(){return benchmarkPrompt;}
    public String expected(){return expected;}
    public String harness(){return harness;}
}
