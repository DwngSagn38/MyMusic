package com.example.mymusic.model

import android.net.Uri
import android.os.Parcel
import android.os.Parcelable

data class MusicItem(
    val id: Long,
    val title: String,
    val artist: String,
    val duration: Long,
    val path: String,
    val uri: Uri? = null,
    val isDownloaded: Boolean = false,
    val albumId: Long = 0L,
    val dateAdded: Long = 0L,
    val size: Long = 0L,
    /** Drive file id of companion .lrc/.txt (same folder, same base name). */
    val lyricDriveId: String? = null
) : Parcelable {

    constructor(parcel: Parcel) : this(
        id = parcel.readLong(),
        title = parcel.readString() ?: "",
        artist = parcel.readString() ?: "",
        duration = parcel.readLong(),
        path = parcel.readString() ?: "",
        uri = parcel.readParcelable(Uri::class.java.classLoader),
        isDownloaded = parcel.readByte() != 0.toByte(),
        albumId = parcel.readLong(),
        dateAdded = parcel.readLong(),
        size = parcel.readLong(),
        lyricDriveId = parcel.readString()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeLong(id)
        parcel.writeString(title)
        parcel.writeString(artist)
        parcel.writeLong(duration)
        parcel.writeString(path)
        parcel.writeParcelable(uri, flags)
        parcel.writeByte(if (isDownloaded) 1 else 0)
        parcel.writeLong(albumId)
        parcel.writeLong(dateAdded)
        parcel.writeLong(size)
        parcel.writeString(lyricDriveId)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<MusicItem> {
        override fun createFromParcel(parcel: Parcel): MusicItem = MusicItem(parcel)
        override fun newArray(size: Int): Array<MusicItem?> = arrayOfNulls(size)
    }
}
