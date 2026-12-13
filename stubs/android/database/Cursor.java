package android.database;
public interface Cursor {
    boolean moveToFirst();
    boolean moveToNext();
    int getColumnIndex(String columnName);
    int getInt(int columnIndex);
    String getString(int columnIndex);
    void close();
}
