package com.tridev.callsecurepro.ui.dial;

import java.util.ArrayList;
import java.util.List;

/** Pure local T9 mapping, with offsets into original displayed text. */
final class T9Matcher {
    private T9Matcher() {}
    static String digits(String value) {
        StringBuilder result = new StringBuilder();
        for (int i=0;i<value.length();i++) {
            int d=Character.digit(value.charAt(i),10);
            if(d>=0) result.append(d);
        }
        return result.toString();
    }
    static int[] numberMatch(String number,String query) {
        if(query.isEmpty()) return null;
        StringBuilder code=new StringBuilder();
        List<Integer> offsets=new ArrayList<>();
        for(int i=0;i<number.length();i++){
            int d=Character.digit(number.charAt(i),10);
            if(d>=0){code.append(d); offsets.add(i);}
        }
        int start=code.indexOf(query);
        return start<0?null:new int[]{offsets.get(start), offsets.get(start+query.length()-1)+1};
    }
    static int[] nameMatch(String name,String query) {
        if(query.isEmpty()) return null;
        StringBuilder code=new StringBuilder();
        List<Integer> offsets=new ArrayList<>();
        for(int i=0;i<name.length();i++){
            char ch=Character.toUpperCase(name.charAt(i));
            int key=ch>='A'&&ch<='C'?2:ch>='D'&&ch<='F'?3:ch>='G'&&ch<='I'?4:
                    ch>='J'&&ch<='L'?5:ch>='M'&&ch<='O'?6:ch>='P'&&ch<='S'?7:
                    ch>='T'&&ch<='V'?8:ch>='W'&&ch<='Z'?9:-1;
            if(key>=0){code.append(key); offsets.add(i);}
            else if(Character.isLetterOrDigit(ch)){code.append('!'); offsets.add(i);}
        }
        int start=code.indexOf(query);
        return start<0?null:new int[]{offsets.get(start),offsets.get(start+query.length()-1)+1};
    }
}
